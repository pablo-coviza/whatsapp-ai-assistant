package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.application.settings.ChainSettings;
import com.pablocoviza.assistant.application.settings.ConversationSettings;
import com.pablocoviza.assistant.application.settings.EnglishTexts;
import com.pablocoviza.assistant.application.settings.MetaRates;
import com.pablocoviza.assistant.application.settings.ModelPrice;
import com.pablocoviza.assistant.application.settings.Pricing;
import com.pablocoviza.assistant.application.settings.QuotaLimits;
import com.pablocoviza.assistant.application.settings.ReplySettings;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Attention;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Outcome;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Reason;
import com.pablocoviza.assistant.domain.agenda.TimeRange;
import com.pablocoviza.assistant.domain.model.AttentionResult;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.BusinessNotice;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.IncomingMessage;
import com.pablocoviza.assistant.domain.model.MessageType;
import com.pablocoviza.assistant.domain.model.OpeningHours;
import com.pablocoviza.assistant.driven.memory.ConfiguredBusinessRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryContactActivityRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryContactPauseRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryConversationRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryProcessedMessageRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryUsageRepository;
import com.pablocoviza.assistant.support.AgendaFixtures;
import com.pablocoviza.assistant.support.FakeAiProvider;
import com.pablocoviza.assistant.support.FakeTelemetry;
import com.pablocoviza.assistant.support.MutableClock;
import com.pablocoviza.assistant.support.TestPrivacyKeys;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * WhatsApp en inglés (12/12/2026): al cliente que escribe en inglés se le contesta en inglés, en los textos fijos y con
 * la IA, y al que escribe en castellano, exactamente lo de siempre. El idioma lo dice el mensaje; si no lo dice («ok»,
 * una foto), lo que escribió antes; y si tampoco, español. El reloj arranca el lunes 26/10/2026 a las 11:00 de Madrid,
 * con el negocio abierto.
 */
class EnglishAttentionTest {

    private static final String PHONE_NUMBER_ID = "1234567890";
    private static final ContactId CONTACT = new ContactId("34600000001");
    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    private static final OpeningHours HOURS = new OpeningHours(Map.of(
            DayOfWeek.MONDAY, List.of(TimeRange.parse("10:00-14:00"), TimeRange.parse("16:00-20:00")),
            DayOfWeek.TUESDAY, List.of(TimeRange.parse("10:00-14:00"), TimeRange.parse("16:00-20:00"))),
            Set.of());
    private static final String FICHA = "Eres el asistente de Estudio Nora. Contestas en español. El facial cuesta 30 €.";
    private static final Business NORA = new Business(new BusinessId("estudio-nora"), "Estudio Nora", PHONE_NUMBER_ID,
            FICHA, "Ahora mismo no puedo contestarte.", "nora@negocio.example", null, null, null, null, HOURS, null, true);
    /** La misma, sin app de WhatsApp: en salud no se calla. */
    private static final Business NORA_SIN_APP = new Business(NORA.id(), NORA.name(), PHONE_NUMBER_ID, FICHA,
            NORA.fallbackReply(), "nora@negocio.example", null, null, null, null, HOURS);
    private static final String NOTICE_ES = "Hola, soy el asistente virtual con IA de Estudio Nora. Si prefieres que te"
            + " conteste una persona, escribe PERSONA.\n\n";
    private static final String NOTICE_EN = "Hi, I'm the AI virtual assistant of Estudio Nora. If you'd rather talk to a"
            + " person, type PERSON.\n\n";

    private final MutableClock clock = new MutableClock(Instant.parse("2026-10-26T10:00:00Z"), MADRID);
    private final Pseudonymizer pseudonymizer = TestPrivacyKeys.pseudonymizer(NORA.id(), AgendaFixtures.CENTRO);
    private final InMemoryUsageRepository usage = new InMemoryUsageRepository();
    private final InMemoryContactPauseRepository pauses = new InMemoryContactPauseRepository();
    private final InMemoryContactActivityRepository activity = new InMemoryContactActivityRepository();
    private final InMemoryProcessedMessageRepository processed = new InMemoryProcessedMessageRepository(Duration.ofDays(8), clock);
    private final InMemoryConversationRepository conversations = new InMemoryConversationRepository(clock);
    private final List<String> sent = new ArrayList<>();
    private final List<BusinessNotice> notices = new ArrayList<>();
    private final FakeAiProvider claude = new FakeAiProvider("claude-vertex");
    private final FakeTelemetry telemetry = new FakeTelemetry();
    private final WhatsAppSender sender = (business, to, text) -> {
        sent.add(text);
        return Optional.of("wamid.salida." + sent.size());
    };
    private int sequence;

    @Test
    void personEnInglesRecibeElAvisoDeIaYElTraspasoEnInglesConLaHora() {
        AttentionResult result = service(NORA).attend(text("PERSON"));

        assertThat(result).isEqualTo(new AttentionResult.Delegated("el cliente pide una persona"));
        assertThat(sent).containsExactly(NOTICE_EN + "OK. I'm passing your message to Estudio Nora so a person can answer"
                + " you. They'll write to you today before 14:00. Until then I won't reply here.");
        assertThat(notices).as("el negocio se entera igual").hasSize(1);
        assertThat(pauses.pausedUntil(NORA.id(), pseudonymizer.pseudonymOf(NORA.id(), CONTACT))).isPresent();
    }

    @Test
    void personaEnCastellanoSigueSaliendoComoSiempre() {
        service(NORA).attend(text("PERSONA"));

        assertThat(sent).containsExactly(NOTICE_ES + "Vale. Le paso tu mensaje a Estudio Nora para que te conteste una"
                + " persona. Te escriben hoy antes de las 14:00. Hasta entonces no te contesto yo por aquí.");
    }

    @Test
    void pedirUnaPersonaConUnaFraseEnInglesTambienPasaAlNegocio() {
        AttentionResult result = service(NORA).attend(text("Hi, can I talk to someone please?"));

        assertThat(result).isEqualTo(new AttentionResult.Delegated("el cliente pide una persona"));
        assertThat(sent).singleElement().asString().startsWith(NOTICE_EN + "OK. I'm passing your message to Estudio Nora");
    }

    @Test
    void fueraDeHorarioLaHoraQuePrometeVaEnIngles() {
        clock.set(Instant.parse("2026-10-26T21:30:00Z")); // 22:30 del lunes

        service(NORA).attend(text("I want to make a complaint"));

        assertThat(sent).containsExactly(NOTICE_EN + "I'm sorry that happened. I'm passing your message to Estudio Nora so"
                + " a person can look into it and answer you. They'll write to you on Tuesday 27 October, between 10:00"
                + " and 14:00. Until then I won't reply here.");
    }

    @Test
    void unTemaDeSaludEnInglesPasaAlNegocioSinEcoYSinContacto() {
        AttentionResult result = service(NORA).attend(text("I'm pregnant, can I still get the keratin treatment?"));

        assertThat(result).isEqualTo(new AttentionResult.Delegated("un tema de salud"));
        assertThat(sent).containsExactly(NOTICE_EN + "It's better that a person from Estudio Nora answers this, not me."
                + " They'll write to you today before 14:00. Until then I won't reply here.");
        assertThat(sent.getFirst()).doesNotContainIgnoringCase("pregnan").doesNotContainIgnoringCase("keratin");
        assertThat(claude.calls()).as("no llega a la IA").isZero();
        Attention attention = telemetry.of(Attention.class).getFirst();
        assertThat(attention.reason()).isEqualTo(Reason.SALUD);
        assertThat(attention.contact()).as("atencion sin contacto (I10)").isNull();
        assertThat(notices.getFirst().pseudonym()).as("el aviso de salud no lleva seudónimo").isNull();
    }

    @Test
    void unTemaDeSaludEnInglesSinAppNoSeCallaYLoDiceEnIngles() {
        service(NORA_SIN_APP).attend(text("I have a rash where you waxed me"));

        assertThat(sent).containsExactly(NOTICE_EN + "It's better to talk about this with a person from Estudio Nora, in"
                + " person or by phone. For anything else, I'm still here.");
        assertThat(pauses.pausedUntil(NORA.id(), pseudonymizer.pseudonymOf(NORA.id(), CONTACT))).isEmpty();
    }

    @Test
    void aUnaPreguntaEnInglesLaIaRecibeLaNormaDeIdiomaYLaRespuestaLlevaElAvisoEnIngles() {
        claude.replyingWith("The facial is 30 €.");

        AttentionResult result = service(NORA).attend(text("Hello, how much is a facial?"));

        assertThat(result).isInstanceOf(AttentionResult.Replied.class);
        assertThat(sent).containsExactly(NOTICE_EN + "The facial is 30 €.");
        assertThat(claude.lastRequest().instructions())
                .isEqualTo(ConversationPrompt.instructions(FICHA, List.of(), ReplyLanguage.EN, false))
                .contains("contéstale en inglés, aunque arriba ponga que contestas en español");
    }

    @Test
    void aUnaPreguntaEnCastellanoLaIaRecibeExactamenteLoDeSiempre() {
        claude.replyingWith("El facial cuesta 30 €.");

        service(NORA).attend(text("Hola, ¿cuánto cuesta un facial?"));

        assertThat(sent).containsExactly(NOTICE_ES + "El facial cuesta 30 €.");
        assertThat(claude.lastRequest().instructions()).isEqualTo(ConversationPrompt.instructions(FICHA));
    }

    @Test
    void unMensajeQueNoDiceElIdiomaSigueElDeLoQueEscribioAntes() {
        AttendMessageService service = service(NORA);
        claude.replyingWith("The facial is 30 €.");
        service.attend(text("How much is a facial?"));
        clock.advance(Duration.ofMinutes(1));

        service.attend(text("Ok 👍"));

        assertThat(claude.lastRequest().instructions()).as("sigue en inglés")
                .isEqualTo(ConversationPrompt.instructions(FICHA, List.of(), ReplyLanguage.EN, false));

        // Y si luego escribe en castellano, vuelve al castellano en ese mismo mensaje.
        clock.advance(Duration.ofMinutes(1));
        service.attend(text("Vale, ¿y dónde estáis?"));

        assertThat(claude.lastRequest().instructions()).isEqualTo(ConversationPrompt.instructions(FICHA));
    }

    @Test
    void unaFotoTrasEscribirEnInglesRecibeElTextoFijoEnInglesYSinNadaAntesEnCastellano() {
        AttendMessageService service = service(NORA);

        service.attend(media());

        assertThat(sent).as("este texto fijo va sin el aviso de IA, como siempre").containsExactly("Solo leo mensajes escritos.");

        claude.replyingWith("The facial is 30 €.");
        clock.advance(Duration.ofMinutes(1));
        service.attend(text("How much is a facial?"));
        clock.advance(Duration.ofMinutes(1));
        service.attend(media());

        assertThat(sent.getLast()).isEqualTo(EnglishTexts.DEFAULT.unsupportedType());
    }

    @Test
    void siLaIaNoLoSabeLaRespuestaPrudenteVaEnIngles() {
        claude.replyingWith("[NO_SE]");

        AttentionResult result = service(NORA).attend(text("Do you do eyelash extensions?"));

        assertThat(result).isEqualTo(new AttentionResult.Delegated("la IA no lo sabe"));
        assertThat(sent).containsExactly(NOTICE_EN + "I'm not sure about this and I'd rather not make it up. I'm passing"
                + " it to Estudio Nora so a person can answer you here.");
        assertThat(telemetry.of(Attention.class).getFirst().outcome()).isEqualTo(Outcome.TRASPASO);
    }

    @Test
    void siLaIaNoContestaLaRespuestaFijaSaleEnInglesYLaDeLaFichaSoloEnCastellano() {
        claude.failing();
        AttendMessageService service = service(NORA);

        service.attend(text("What are your opening hours?"));

        assertThat(sent).containsExactly("I can't answer you properly right now, and I'd rather not get it"
                + " wrong. Type PERSON and someone from Estudio Nora will answer you here as soon as they can.");

        clock.advance(Duration.ofMinutes(1));
        service.attend(text("¿Qué horario tenéis?"));

        assertThat(sent.getLast()).isEqualTo("Ahora mismo no puedo contestarte.");
    }

    @Test
    void unImporteQueNoEstaEnLaFichaSeParaTambienEscritoComoEnIngles() {
        claude.thenReply("The facial is €45.").thenReply("The facial is €30.");

        service(NORA).attend(text("How much is a facial?"));

        assertThat(claude.calls()).as("la primera se regenera").isEqualTo(2);
        assertThat(sent).containsExactly(NOTICE_EN + "The facial is €30.");
        assertThat(telemetry.of(Attention.class).getFirst().guardBlocks()).isEqualTo(1);
    }

    private AttendMessageService service(Business business) {
        Pricing pricing = new Pricing(Map.of(
                "claude-vertex", new ModelPrice(new BigDecimal("0.10"), BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("0.50"))),
                new BigDecimal("0.90"), Map.of("ES", new MetaRates(MetaRates.Currency.EUR, new BigDecimal("0.0166"),
                        new BigDecimal("0.0166"), new BigDecimal("0.0585"))), 1000);
        QuotaLimits limits = new QuotaLimits(30, new BigDecimal("30"), 80);
        return new AttendMessageService(
                processed,
                pseudonymizer,
                new ConfiguredBusinessRepository(List.of(business)),
                pauses,
                new QuotaPolicy(usage, limits, new CostCalculator(pricing)),
                new AiProviderChain(List.of(claude), new ChainSettings(1, 3, Duration.ofMinutes(5)), clock, telemetry),
                (b, to, text) -> sender.sendText(b, to, text),
                usage,
                new CostCalculator(pricing),
                (b, notice) -> notices.add(notice),
                notice -> { },
                limits,
                new ReplySettings(400, 150, "Solo leo mensajes escritos.", Duration.ofMinutes(1430),
                        "Hola, soy el asistente virtual con IA de {negocio}. Si prefieres que te conteste una persona,"
                                + " escribe PERSONA.", null, null),
                clock,
                telemetry,
                null,
                conversations,
                new ConversationSettings(Duration.ofHours(24), 8, 600), activity);
    }

    private IncomingMessage text(String body) {
        return new IncomingMessage("wamid." + (++sequence), PHONE_NUMBER_ID, CONTACT, MessageType.TEXT, body, clock.instant());
    }

    private IncomingMessage media() {
        return new IncomingMessage("wamid." + (++sequence), PHONE_NUMBER_ID, CONTACT, MessageType.UNSUPPORTED, "",
                clock.instant());
    }
}
