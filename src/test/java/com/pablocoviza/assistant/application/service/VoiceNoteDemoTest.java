package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.settings.ChainSettings;
import com.pablocoviza.assistant.application.settings.ConversationSettings;
import com.pablocoviza.assistant.application.settings.DemoSettings;
import com.pablocoviza.assistant.application.settings.MetaRates;
import com.pablocoviza.assistant.application.settings.ModelPrice;
import com.pablocoviza.assistant.application.settings.Pricing;
import com.pablocoviza.assistant.application.settings.QuotaLimits;
import com.pablocoviza.assistant.application.settings.ReplySettings;
import com.pablocoviza.assistant.application.settings.VoiceSettings;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Attention;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaCrossed;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaKind;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Reason;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.TranscriptionResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.VoiceTranscription;
import com.pablocoviza.assistant.domain.model.AttentionResult;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.BusinessNotice;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.DemoProfile;
import com.pablocoviza.assistant.domain.model.IncomingMessage;
import com.pablocoviza.assistant.domain.model.MediaRef;
import com.pablocoviza.assistant.domain.model.MessageType;
import com.pablocoviza.assistant.domain.model.OperatorNotice;
import com.pablocoviza.assistant.driven.memory.ConfiguredBusinessRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryContactActivityRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryContactPauseRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryConversationRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryDemoLinkRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryDemoProfileRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryProcessedMessageRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryUsageRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryVoiceSwitchRepository;
import com.pablocoviza.assistant.support.FakeAiProvider;
import com.pablocoviza.assistant.support.FakeMediaDownloader;
import com.pablocoviza.assistant.support.FakeTelemetry;
import com.pablocoviza.assistant.support.FakeTranscription;
import com.pablocoviza.assistant.support.MutableClock;
import com.pablocoviza.assistant.support.TestControls;
import com.pablocoviza.assistant.support.TestPrivacyKeys;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Las notas de voz en una demo por contacto (docs/voz/03-diseno.md, 3.13 y 3.14; docs/demo-por-contacto.md): el contacto
 * que abrió una demo con su código se atiende como el negocio «demo-…», con el interruptor de esa demo y con topes más
 * cortos: 30 s por nota, 10 notas al día entre todos y 0,50 € de voz al mes.
 */
class VoiceNoteDemoTest {

    private static final String PHONE_NUMBER_ID = "1234567890";
    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    private static final YearMonth MONTH = YearMonth.of(2026, 11);
    private static final Business BASE = new Business(new BusinessId("barberia-norte"), "Barbería Norte", PHONE_NUMBER_ID,
            "Eres el asistente de Barbería Norte.", "Ahora mismo no puedo contestarte.", "norte@negocio.example", null, null,
            null, null, null);
    private static final BusinessId LOLA = new BusinessId("demo-peluqueria-lola");
    private static final MediaRef OGG = new MediaRef("1000000000000987", "audio/ogg; codecs=opus", true);
    private static final VoiceSettings.Texts TEXTS = VoiceSettings.Texts.DEFAULT;

    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-12T10:00:00Z"), MADRID);
    private final Pseudonymizer pseudonymizer = TestPrivacyKeys.pseudonymizerWithDemo(BASE.id(), BASE.id());
    private final InMemoryUsageRepository usage = new InMemoryUsageRepository();
    private final InMemoryVoiceSwitchRepository switches = new InMemoryVoiceSwitchRepository();
    private final InMemoryDemoProfileRepository demoProfiles = new InMemoryDemoProfileRepository();
    private final List<String> sent = new ArrayList<>();
    private final List<BusinessNotice> notices = new ArrayList<>();
    private final List<OperatorNotice> operatorNotices = new ArrayList<>();
    private final FakeAiProvider claude = new FakeAiProvider("claude-vertex");
    private final FakeTelemetry telemetry = new FakeTelemetry();
    private final FakeMediaDownloader downloader = new FakeMediaDownloader();
    private final FakeTranscription transcription = new FakeTranscription();
    private final DemoSettings demoSettings = new DemoSettings(BASE.id(), Duration.ofDays(7), "Esto es una demo.");
    private AttendMessageService service;
    private int sequence;

    @BeforeEach
    void setUp() {
        demoProfiles.save(new DemoProfile("peluqueria-lola", 1, "Eres el asistente de Peluquería Lola.", clock.instant()));
        switches.set(LOLA, true);
        service = service();
    }

    /** La demo tiene su propio interruptor: encendida la suya, su contacto manda audios aunque el negocio base no. */
    @Test
    void enUnaDemoConLaVozEncendidaUnaNotaSeTranscribeYCuentaEnLaDemo() {
        ContactId ana = contactInDemo(1);
        downloader.note(Duration.ofSeconds(20));

        AttentionResult result = service.attend(note(ana));

        assertThat(result).isEqualTo(new AttentionResult.Replied("claude-vertex"));
        assertThat(usage.businessUsage(LOLA, MONTH).voiceCost()).as("20 s en el mes de la demo").isEqualByComparingTo("0.0048");
        assertThat(usage.demosUsage(BASE.id(), MONTH).voiceCost()).as("y en el total de las demos").isEqualByComparingTo("0.0048");
        assertThat(usage.businessUsage(BASE.id(), MONTH).voiceCost()).isEqualByComparingTo("0");

        assertThat(service.attend(note(new ContactId("34600009999")))).as("en el negocio base, con su voz apagada, lo de hoy")
                .isEqualTo(new AttentionResult.CannedReplied("tipo no soportado: AUDIO"));
    }

    @Test
    void enUnaDemoUnAudioDe40SegundosRecibeElTextoDeLos30SinTranscribirse() {
        ContactId ana = contactInDemo(1);
        downloader.note(Duration.ofSeconds(40));

        AttentionResult result = service.attend(note(ana));

        assertThat(result).isInstanceOf(AttentionResult.CannedReplied.class);
        assertThat(sent).last().isEqualTo(TEXTS.audioTooLongDemo()).asString().contains("30 segundos");
        assertThat(transcription.calls()).isEmpty();
        assertThat(telemetry.of(VoiceTranscription.class)).singleElement().extracting(VoiceTranscription::result)
                .isEqualTo(TranscriptionResult.DEMASIADO_LARGO);
        assertThat(usage.businessUsage(LOLA, MONTH).voiceCost()).isEqualByComparingTo("0");
    }

    /** Diez notas al día por demo, entre todos los que la prueban: la undécima no entra, y nadie recibe un aviso. */
    @Test
    void laNotaOnceDelDiaDeUnaDemoNoEntra() {
        downloader.note(Duration.ofSeconds(10));
        for (int i = 1; i <= 10; i++) {
            assertThat(service.attend(note(contactInDemo(i)))).as("nota " + i).isEqualTo(new AttentionResult.Replied("claude-vertex"));
        }
        ContactId eleventh = contactInDemo(11);
        sent.clear();
        int downloads = downloader.calls().size();

        AttentionResult result = service.attend(note(eleventh));

        assertThat(result).isInstanceOf(AttentionResult.CannedReplied.class);
        assertThat(sent).containsExactly(TEXTS.audioCap());
        assertThat(downloader.calls()).hasSize(downloads);
        assertThat(telemetry.of(VoiceTranscription.class)).last().extracting(VoiceTranscription::result)
                .isEqualTo(TranscriptionResult.TOPE_DEMO);
        assertThat(telemetry.of(Attention.class)).last().extracting(Attention::reason).isEqualTo(Reason.AUDIO_TOPE);
        assertThat(telemetry.of(QuotaCrossed.class)).extracting(QuotaCrossed::kind).containsExactly(QuotaKind.NOTAS_DEMO);
        assertThat(notices).as("una demo no tiene negocio detrás").isEmpty();

        clock.advance(Duration.ofDays(1));
        assertThat(service.attend(note(eleventh))).as("mañana vuelve a tener sus diez")
                .isEqualTo(new AttentionResult.Replied("claude-vertex"));
    }

    /** El contacto de una demo que pasa sus 10 minutos de audio recibe su texto, pero no hay negocio al que avisar. */
    @Test
    void elTopeDeAudioDeUnContactoEnUnaDemoNoAvisaANadie() {
        ContactId ana = contactInDemo(1);
        usage.add("voz-contacto:%s:%s:%s".formatted(LOLA.value(), pseudonymizer.pseudonymOf(LOLA, ana).value(), "2026-11-12"), 590);

        service.attend(note(ana));

        assertThat(sent).last().isEqualTo(TEXTS.audioCap());
        assertThat(notices).isEmpty();
        assertThat(telemetry.of(QuotaCrossed.class)).extracting(QuotaCrossed::kind).containsExactly(QuotaKind.AUDIO_CONTACTO_DIARIO);
    }

    /** El tope de voz del mes de una demo son 0,50 €: pasado, solo se entera Pablo. */
    @Test
    void pasadoElTopeDeVozDeLaDemoSeApagaSuVoz() {
        ContactId ana = contactInDemo(1);
        usage.addDemoVoiceCost(LOLA, BASE.id(), MONTH, new BigDecimal("0.50"));

        service.attend(note(ana));

        assertThat(sent).last().isEqualTo(TEXTS.audioUnavailable());
        assertThat(downloader.calls()).isEmpty();
        assertThat(notices).isEmpty();
        assertThat(operatorNotices).filteredOn(notice -> notice.kind().equals("presupuesto")).singleElement()
                .extracting(OperatorNotice::text).asString().contains("Tope de voz");
    }

    /** Un contacto nuevo que abre la demo con su código: desde ahí se le atiende como «demo-peluqueria-lola». */
    private ContactId contactInDemo(int n) {
        ContactId contact = new ContactId("346000001%02d".formatted(n));
        assertThat(service.attend(new IncomingMessage("wamid." + (++sequence), PHONE_NUMBER_ID, contact, MessageType.TEXT,
                "Hola, quiero ver mi demo: DEMO-peluqueria-lola", clock.instant())))
                .isEqualTo(new AttentionResult.CannedReplied("saludo de la demo"));
        return contact;
    }

    private IncomingMessage note(ContactId contact) {
        return new IncomingMessage("wamid." + (++sequence), PHONE_NUMBER_ID, contact, MessageType.AUDIO, "", clock.instant(), null,
                OGG, false);
    }

    private AttendMessageService service() {
        Pricing pricing = new Pricing(Map.of(
                "claude-vertex", new ModelPrice(new BigDecimal("0.10"), BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("0.50"))),
                new BigDecimal("0.90"), Map.of("ES", new MetaRates(MetaRates.Currency.EUR, new BigDecimal("0.0166"),
                        new BigDecimal("0.0166"), new BigDecimal("0.0585"))), 1000);
        CostCalculator costs = new CostCalculator(pricing);
        QuotaLimits limits = new QuotaLimits(30, new BigDecimal("10"), 80, 200);
        QuotaPolicy quotas = new QuotaPolicy(usage, limits, costs, demoSettings);
        VoiceSettings voice = VoiceSettings.on();
        DemoProfiles profiles = new DemoProfiles(demoProfiles, profile -> new Business(profile.businessId(), "Peluquería Lola",
                PHONE_NUMBER_ID, profile.yaml(), "Esto es una demo.", null, null, null), DemoSettings.DEFAULT_PROFILE_TTL, clock);
        VoiceQuota quota = new VoiceQuota(voice.limits(), usage, quotas, costs, new BudgetNotices(usage, costs,
                (business, notice) -> notices.add(notice), operatorNotices::add, telemetry), telemetry, clock);
        return new AttendMessageService(
                new InMemoryProcessedMessageRepository(Duration.ofDays(8), clock),
                pseudonymizer,
                new ConfiguredBusinessRepository(List.of(BASE)),
                new InMemoryContactPauseRepository(),
                quotas,
                new AiProviderChain(List.of(claude), new ChainSettings(1, 3, Duration.ofMinutes(5)), clock, telemetry),
                (business, to, text) -> {
                    sent.add(text);
                    return Optional.of("wamid.salida." + sent.size());
                },
                usage,
                costs,
                (business, notice) -> notices.add(notice),
                operatorNotices::add,
                limits,
                new ReplySettings(400, 150, "Solo leo mensajes escritos.", Duration.ofMinutes(1430)),
                clock,
                telemetry,
                null,
                new InMemoryConversationRepository(clock),
                new ConversationSettings(Duration.ofHours(24), 8, 600),
                new InMemoryContactActivityRepository(),
                TestControls.inMemory(clock),
                new DemoResolver(demoSettings, profiles, new InMemoryDemoLinkRepository()),
                voice,
                new VoiceNoteService(voice, downloader, transcription, quota, telemetry, clock),
                new VoiceSwitch(switches, clock));
    }
}
