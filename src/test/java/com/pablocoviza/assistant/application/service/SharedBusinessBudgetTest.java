package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.BusinessNotifier;
import com.pablocoviza.assistant.application.port.out.OperatorNotifier;
import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.application.settings.ChainSettings;
import com.pablocoviza.assistant.application.settings.ConversationSettings;
import com.pablocoviza.assistant.application.settings.MetaRates;
import com.pablocoviza.assistant.application.settings.ModelPrice;
import com.pablocoviza.assistant.application.settings.Pricing;
import com.pablocoviza.assistant.application.settings.QuotaLimits;
import com.pablocoviza.assistant.application.settings.ReplySettings;
import com.pablocoviza.assistant.application.settings.WebChatSettings;
import com.pablocoviza.assistant.domain.model.AttentionResult;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.BusinessMonthlyUsage;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.IncomingMessage;
import com.pablocoviza.assistant.domain.model.MessageType;
import com.pablocoviza.assistant.domain.model.WebChatQuestion;
import com.pablocoviza.assistant.domain.model.WebChatReply;
import com.pablocoviza.assistant.driven.memory.ConfiguredBusinessRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryContactPauseRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryContactActivityRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryConversationRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryProcessedMessageRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryUsageRepository;
import com.pablocoviza.assistant.support.FakeAiProvider;
import com.pablocoviza.assistant.support.FakeTelemetry;
import com.pablocoviza.assistant.support.MutableClock;
import com.pablocoviza.assistant.support.TestPrivacyKeys;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Un negocio con WhatsApp y web es un solo negocio (decidido por Pablo el 26/10/2026): su chat de la web lleva su id,
 * gasta en su mismo mes y lo corta el mismo presupuesto, con un solo aviso, pero sus topes de la web van aparte de los
 * de WhatsApp. Con los dos servicios de verdad sobre el mismo contador.
 */
class SharedBusinessBudgetTest {

    private static final String PHONE_NUMBER_ID = "1234567890";
    private static final YearMonth MONTH = YearMonth.of(2026, 10);
    private static final String IP = "203.0.113.7";
    /** Presupuesto de 10 € con el corte al 200 %, como en producción; 30 mensajes por contacto en WhatsApp. */
    private static final QuotaLimits WHATSAPP = new QuotaLimits(30, new BigDecimal("10"), 80, 200);

    private final InMemoryContactActivityRepository activity = new InMemoryContactActivityRepository();

    private final MutableClock clock = new MutableClock(Instant.parse("2026-10-14T10:00:00Z"), ZoneId.of("Europe/Madrid"));
    private final BusinessId nora = businessId();
    private final Business business = new Business(nora, "Estudio Nora", PHONE_NUMBER_ID,
            "Eres el asistente de Estudio Nora.", "Ahora mismo no puedo contestarte, te escribimos en un rato.",
            "nora@negocio.example", null, null);
    private final UsageRepository usage = usage(clock);
    private final Pseudonymizer pseudonymizer = TestPrivacyKeys.pseudonymizer(nora);
    private final FakeAiProvider claude = new FakeAiProvider("claude-vertex");
    private final FakeAiProvider gemini = new FakeAiProvider("gemini-vertex");
    private final FakeTelemetry telemetry = new FakeTelemetry();
    private final List<String> sent = new ArrayList<>();
    private final List<String> businessNotices = new ArrayList<>();
    private final List<String> operatorNotices = new ArrayList<>();
    private final BusinessNotifier businessNotifier =
            (business, notice) -> businessNotices.add(business.id().value() + " " + business.ownerEmail() + " " + notice.kind());
    private final OperatorNotifier operatorNotifier = notice -> operatorNotices.add(notice.text());
    private final CostCalculator costs = new CostCalculator(new Pricing(Map.of(
            "claude-vertex", price("0.10", "0.50"),
            "gemini-vertex", price("0.10", "0.40")),
            // 5.000 × 0,10 $ + 300 × 0,50 $ = 650 µ$, a 0,90 €/$: 0,000585 € por respuesta.
            new BigDecimal("0.90"), Map.of("ES", new MetaRates(MetaRates.Currency.EUR, new BigDecimal("0.0166"), new BigDecimal("0.0166"), new BigDecimal("0.0585"))), 1000));
    private int sequence;

    /** El id del negocio. En el emulador, uno nuevo en cada prueba: sus contadores duran entre ejecuciones. */
    BusinessId businessId() {
        return new BusinessId("estudio-nora");
    }

    UsageRepository usage(Clock clock) {
        return new InMemoryUsageRepository();
    }

    @Test
    void loQueGastaLaWebCuentaEnElMesDelNegocio() {
        WebChatReply web = web(20, 40).answer(question(UUID.randomUUID()));
        whatsApp(WHATSAPP).attend(text("¿Cuánto cuesta un facial?"));

        assertThat(web.kind()).isEqualTo(WebChatReply.Kind.AI);
        BusinessMonthlyUsage month = usage.businessUsage(nora, MONTH);
        assertThat(month.replies()).as("solo WhatsApp manda mensajes que cobra Meta").isEqualTo(1);
        assertThat(month.aiCost()).as("la IA de la web y la de WhatsApp, en el mismo mes").isEqualByComparingTo("0.001170");
    }

    @Test
    void elCortePorLaWebParaLosDosCanalesYAvisaUnaVezAlNegocio() {
        usage.addBusinessUsage(nora, MONTH, 0, new BigDecimal("20"));

        WebChatReply web = web(20, 40).answer(question(UUID.randomUUID()));
        AttentionResult whatsApp = whatsApp(WHATSAPP).attend(text("Hola"));

        assertThat(web).isEqualTo(new WebChatReply("Nora: ahora no puedo contestar bien.", WebChatReply.Kind.FALLBACK));
        assertThat(whatsApp).isInstanceOf(AttentionResult.CannedReplied.class);
        assertThat(sent).containsExactly(business.fallbackReply());
        assertThat(claude.calls()).isZero();
        assertThat(businessNotices).as("un aviso, al correo del negocio, aunque lo cortara la web")
                .containsExactly(nora.value() + " nora@negocio.example corte_presupuesto");
        assertThat(operatorNotices).singleElement().asString().startsWith("Tope duro del presupuesto alcanzado");
    }

    @Test
    void elCortePorWhatsAppTambienParaLaWebSinOtroAviso() {
        usage.addBusinessUsage(nora, MONTH, 0, new BigDecimal("20"));

        whatsApp(WHATSAPP).attend(text("Hola"));
        WebChatReply web = web(20, 40).answer(question(UUID.randomUUID()));

        assertThat(web.kind()).isEqualTo(WebChatReply.Kind.FALLBACK);
        assertThat(businessNotices).hasSize(1);
        assertThat(operatorNotices).hasSize(1);
    }

    /** El aviso del 80 % sale una vez al mes, aunque lo cruce la web y luego siga gastando WhatsApp. */
    @Test
    void elAvisoDelPresupuestoSaleUnaVezLoCruceQuienLoCruce() {
        usage.addBusinessUsage(nora, MONTH, 0, new BigDecimal("8"));

        web(20, 40).answer(question(UUID.randomUUID()));
        whatsApp(WHATSAPP).attend(text("Hola"));

        assertThat(operatorNotices).singleElement().asString().startsWith("El negocio lleva 8.000585 € de 10 €");
    }

    /** Los topes de la web (conversación, IP y día) no gastan los de WhatsApp, ni al revés. */
    @Test
    void losTopesDeLaWebVanAparteDeLosDeWhatsApp() {
        WebChatService web = web(2, 3);
        UUID conversation = UUID.randomUUID();
        web.answer(question(conversation));
        web.answer(question(conversation));
        assertThat(web.answer(question(conversation)).kind()).as("la conversación, en su tope de la web")
                .isEqualTo(WebChatReply.Kind.LIMIT);
        assertThat(web.answer(question(UUID.randomUUID())).kind()).as("el día de la web, en su tope de 3")
                .isEqualTo(WebChatReply.Kind.LIMIT);

        AttendMessageService whatsApp = whatsApp(new QuotaLimits(1, new BigDecimal("10"), 80, 200));
        assertThat(whatsApp.attend(text("Hola"))).as("WhatsApp sigue con su tope entero")
                .isInstanceOf(AttentionResult.Replied.class);
        assertThat(whatsApp.attend(text("Otra"))).as("y su tope por contacto es el suyo, de 1")
                .isNotInstanceOf(AttentionResult.Replied.class);
        assertThat(web(2, 40).answer(question(UUID.randomUUID())).kind()).as("la web no se entera del tope de WhatsApp")
                .isEqualTo(WebChatReply.Kind.AI);
    }

    private WebChatService web(int perConversation, int perDay) {
        WebChatSettings chat = new WebChatSettings(nora, "Estudio Nora",
                "Eres el asistente de Estudio Nora.\n\nNormas de este chat…", "Nora: ahora no puedo contestar bien.",
                "Nora: por hoy no puedo contestar más.", 400, 500, 6, 600, Math.min(20, perDay), perDay,
                new QuotaLimits(perConversation, WHATSAPP.monthlyBudgetEur(), WHATSAPP.alertPercent(),
                        WHATSAPP.hardCutPercent()),
                true, business.ownerEmail());
        return new WebChatService(List.of(chat), pseudonymizer, usage, chain(), costs, businessNotifier,
                operatorNotifier, new ReplySettings(400, 150, "Solo leo mensajes escritos.", Duration.ofMinutes(1430)),
                clock, telemetry);
    }

    private AttendMessageService whatsApp(QuotaLimits limits) {
        return new AttendMessageService(new InMemoryProcessedMessageRepository(Duration.ofDays(8), clock), pseudonymizer,
                new ConfiguredBusinessRepository(List.of(business)), new InMemoryContactPauseRepository(),
                new QuotaPolicy(usage, limits, costs), chain(),
                (business, to, text) -> {
                    sent.add(text);
                    return Optional.of("wamid.salida." + sent.size());
                },
                usage, costs, businessNotifier, operatorNotifier, limits,
                new ReplySettings(400, 150, "Solo leo mensajes escritos.", Duration.ofMinutes(1430)), clock, telemetry,
                null, new InMemoryConversationRepository(clock), ConversationSettings.OFF, activity);
    }

    private AiProviderChain chain() {
        return new AiProviderChain(List.of(claude, gemini), new ChainSettings(1, 3, Duration.ofMinutes(5)), clock, telemetry);
    }

    private WebChatQuestion question(UUID conversation) {
        return new WebChatQuestion(nora, conversation.toString(), "¿Cuánto cuesta un facial?", List.of(), IP);
    }

    private IncomingMessage text(String body) {
        return new IncomingMessage("wamid." + (++sequence), PHONE_NUMBER_ID, new ContactId("34600000001"),
                MessageType.TEXT, body, clock.instant());
    }

    private static ModelPrice price(String input, String output) {
        return new ModelPrice(new BigDecimal(input), BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal(output));
    }
}
