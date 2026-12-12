package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.MediaDownloader;
import com.pablocoviza.assistant.application.port.out.TranscriptionPort;
import com.pablocoviza.assistant.application.settings.ChainSettings;
import com.pablocoviza.assistant.application.settings.ConversationSettings;
import com.pablocoviza.assistant.application.settings.MetaRates;
import com.pablocoviza.assistant.application.settings.ModelPrice;
import com.pablocoviza.assistant.application.settings.Pricing;
import com.pablocoviza.assistant.application.settings.QuotaLimits;
import com.pablocoviza.assistant.application.settings.ReplySettings;
import com.pablocoviza.assistant.application.settings.VoiceSettings;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Attention;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Origin;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Outcome;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaCrossed;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaKind;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaUnit;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Reason;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.SendReason;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.TranscriptionResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.VoiceTranscription;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.WhatsAppSend;
import com.pablocoviza.assistant.domain.model.AttentionResult;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.BusinessMonthlyUsage;
import com.pablocoviza.assistant.domain.model.BusinessNotice;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.IncomingMessage;
import com.pablocoviza.assistant.domain.model.MediaRef;
import com.pablocoviza.assistant.domain.model.MessageType;
import com.pablocoviza.assistant.domain.model.OperatorNotice;
import com.pablocoviza.assistant.driven.memory.ConfiguredBusinessRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryContactActivityRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryContactPauseRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryConversationRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryProcessedMessageRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryUsageRepository;
import com.pablocoviza.assistant.support.FakeAiProvider;
import com.pablocoviza.assistant.support.FakeMediaDownloader;
import com.pablocoviza.assistant.support.FakeTelemetry;
import com.pablocoviza.assistant.support.FakeTranscription;
import com.pablocoviza.assistant.support.MutableClock;
import com.pablocoviza.assistant.support.TestControls;
import com.pablocoviza.assistant.support.TestPrivacyKeys;
import com.pablocoviza.assistant.support.TestVoice;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Los topes y el coste de la voz por la atención entera (docs/voz/03-diseno.md, 3.13 y 5): qué recibe el cliente, qué
 * queda en los eventos, a quién se avisa y qué se suma al mes. Las reglas de cada tope, una a una, en VoiceQuotaTest.
 */
class VoiceNoteLimitsTest {

    private static final String PHONE_NUMBER_ID = "1234567890";
    private static final ContactId CONTACT = new ContactId("34600000001");
    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    private static final YearMonth MONTH = YearMonth.of(2026, 11);
    private static final Business NORA = new Business(new BusinessId("estudio-nora"), "Estudio Nora", PHONE_NUMBER_ID,
            "Eres el asistente de Estudio Nora.", "Ahora mismo no puedo contestarte.", "nora@negocio.example", null, null,
            null, null, null);
    private static final MediaRef OGG = new MediaRef("1000000000000987", "audio/ogg; codecs=opus", true);
    private static final VoiceSettings.Texts TEXTS = VoiceSettings.Texts.DEFAULT;

    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-12T10:00:00Z"), MADRID);
    private final Pseudonymizer pseudonymizer = TestPrivacyKeys.pseudonymizer(NORA.id());
    private final FailingUsage usage = new FailingUsage();
    private final InMemoryContactPauseRepository pauses = new InMemoryContactPauseRepository();
    private final List<String> sent = new ArrayList<>();
    private final List<BusinessNotice> notices = new ArrayList<>();
    private final List<OperatorNotice> operatorNotices = new ArrayList<>();
    private final FakeAiProvider claude = new FakeAiProvider("claude-vertex");
    private final FakeTelemetry telemetry = new FakeTelemetry();
    private final FakeMediaDownloader downloader = new FakeMediaDownloader();
    private final FakeTranscription transcription = new FakeTranscription();
    private final VoiceSettings voice = VoiceSettings.on();
    private final VoiceQuota quota = TestVoice.quota(voice.limits(), usage, (business, notice) -> notices.add(notice),
            operatorNotices::add, telemetry, clock);
    private int sequence;

    /** Una nota de 15 s: 4.000 µ$ de voz, 0,0036 €, aparte del coste de la IA que la contesta. */
    @Test
    void elCosteDeLaNotaEntraEnElMesAparteDelDeLaIa() {
        downloader.note(Duration.ofSeconds(15));

        AttentionResult result = service().attend(note());

        assertThat(result).isEqualTo(new AttentionResult.Replied("claude-vertex"));
        BusinessMonthlyUsage month = usage.businessUsage(NORA.id(), MONTH);
        assertThat(month.voiceCost()).isEqualByComparingTo("0.0036");
        assertThat(month.aiCost()).isPositive();
        assertThat(month.replies()).isEqualTo(1);
        assertThat(telemetry.of(VoiceTranscription.class)).singleElement().satisfies(event -> {
            assertThat(event.result()).isEqualTo(TranscriptionResult.OK);
            assertThat(event.costUsdMicros()).isEqualByComparingTo("4000");
            assertThat(event.costNotAdded()).isFalse();
        });
        assertThat(telemetry.of(Attention.class)).singleElement().satisfies(attention -> {
            assertThat(attention.voiceCostUsdMicros()).isEqualByComparingTo("4000");
            assertThat(attention.aiCostUsdMicros()).as("el de la IA sigue aparte").isPositive();
        });
        assertThat(quota.contactSeconds(NORA, pseudonym())).isEqualTo(15);
    }

    /** Pasado el tope mensual de voz se apaga solo la voz: el audio recibe su texto y lo escrito se sigue contestando. */
    @Test
    void conElTopeMensualDeVozPasadoSeApagaLaVozYSigueElTexto() {
        usage.addBusinessVoiceCost(NORA.id(), MONTH, new BigDecimal("3"));
        AttendMessageService service = service();

        AttentionResult result = service.attend(note());

        assertThat(result).isInstanceOf(AttentionResult.CannedReplied.class);
        assertThat(sent).containsExactly(TEXTS.audioUnavailable());
        assertThat(downloader.calls()).as("ni se descarga").isEmpty();
        assertThat(telemetry.of(VoiceTranscription.class)).singleElement().extracting(VoiceTranscription::result)
                .isEqualTo(TranscriptionResult.TOPE_VOZ_MES);
        assertThat(telemetry.of(Attention.class)).singleElement().satisfies(attention -> {
            assertThat(attention.outcome()).isEqualTo(Outcome.FIJA);
            assertThat(attention.reason()).isEqualTo(Reason.AUDIO_TOPE);
            assertThat(attention.origin()).isEqualTo(Origin.AUDIO);
        });
        assertThat(telemetry.of(WhatsAppSend.class)).singleElement().extracting(WhatsAppSend::reason).isEqualTo(SendReason.FIJA_AUDIO_TOPE);

        assertThat(service.attend(text("¿Abrís mañana?"))).as("lo escrito se sigue contestando")
                .isEqualTo(new AttentionResult.Replied("claude-vertex"));
    }

    /** La nota que cruza el tope de voz se atiende; el negocio y Pablo se enteran una vez, y la siguiente ya no entra. */
    @Test
    void alCruzarElTopeDeVozAvisaUnaVezYLaSiguienteNotaYaNoEntra() {
        usage.addBusinessVoiceCost(NORA.id(), MONTH, new BigDecimal("2.999"));
        downloader.note(Duration.ofSeconds(15));
        AttendMessageService service = service();

        assertThat(service.attend(note())).isEqualTo(new AttentionResult.Replied("claude-vertex"));
        service.attend(note());
        service.attend(note());

        assertThat(sent).containsExactly("respuesta de claude-vertex", TEXTS.audioUnavailable(), TEXTS.audioUnavailable());
        assertThat(notices).containsExactly(new BusinessNotice.VoiceBudgetCut());
        assertThat(operatorNotices).hasSize(1);
        assertThat(telemetry.of(QuotaCrossed.class)).extracting(QuotaCrossed::kind).containsExactly(QuotaKind.VOZ_80, QuotaKind.VOZ_100);
        assertThat(usage.businessUsage(NORA.id(), MONTH).voiceCost()).isEqualByComparingTo("3.0026");
    }

    /** Diez minutos de audio al día por contacto: la nota que no cabe recibe su texto y el negocio, un aviso al día. */
    @Test
    void elContactoQuePasaDeDiezMinutosDeAudioRecibeSuTextoYElNegocioUnAviso() {
        downloader.note(Duration.ofSeconds(58));
        AttendMessageService service = service();
        for (int i = 0; i < 10; i++) {
            assertThat(service.attend(note())).isEqualTo(new AttentionResult.Replied("claude-vertex"));
        }
        sent.clear();
        telemetry.clear();
        int downloads = downloader.calls().size();

        AttentionResult result = service.attend(note());
        service.attend(note());

        assertThat(result).isInstanceOf(AttentionResult.CannedReplied.class);
        assertThat(sent).containsExactly(TEXTS.audioCap(), TEXTS.audioCap());
        assertThat(downloader.calls()).as("ni se descarga").hasSize(downloads);
        assertThat(telemetry.of(VoiceTranscription.class)).extracting(VoiceTranscription::result)
                .containsOnly(TranscriptionResult.TOPE_CONTACTO);
        assertThat(telemetry.of(Attention.class)).extracting(Attention::reason).containsOnly(Reason.AUDIO_TOPE);
        assertThat(notices).as("un aviso al día, y no el del límite de mensajes")
                .containsExactly(new BusinessNotice.ContactOverVoiceLimit(pseudonym()));
        assertThat(telemetry.of(QuotaCrossed.class)).singleElement().satisfies(crossed -> {
            assertThat(crossed.kind()).isEqualTo(QuotaKind.AUDIO_CONTACTO_DIARIO);
            assertThat(crossed.unit()).isEqualTo(QuotaUnit.SEGUNDOS);
            assertThat(crossed.threshold()).isEqualByComparingTo("600");
            assertThat(crossed.contact()).isEqualTo(pseudonym());
        });
        assertThat(quota.contactSeconds(NORA, pseudonym())).as("lo que no entra no cuenta").isEqualTo(580);

        assertThat(service.attend(text("Vale, te lo escribo: ¿abrís mañana?"))).as("a lo escrito le sigue contestando")
                .isEqualTo(new AttentionResult.Replied("claude-vertex"));
    }

    /** Lo que no llega a transcribirse devuelve su reserva entera y no cuesta nada. */
    @Test
    void unaNotaQueNoSeTranscribeNoGastaNiElTopeDelContactoNiElMes() {
        AttendMessageService service = service();
        downloader.failing(MediaDownloader.Failure.DESCARGA);
        service.attend(note());
        downloader.note(Duration.ofSeconds(75));
        service.attend(note());
        downloader.note(Duration.ofSeconds(5));
        transcription.thenAnswer(new TranscriptionPort.Result.Failed(TranscriptionPort.Failure.ERROR, 0));
        service.attend(note());

        assertThat(sent).containsExactly(TEXTS.audioFailed(), TEXTS.audioTooLong(), TEXTS.audioFailed());
        assertThat(quota.contactSeconds(NORA, pseudonym())).isZero();
        assertThat(usage.businessUsage(NORA.id(), MONTH).voiceCost()).isEqualByComparingTo("0");
        assertThat(telemetry.of(Attention.class)).extracting(Attention::voiceCostUsdMicros)
                .allMatch(cost -> cost.signum() == 0);
    }

    /** Google no contestó a tiempo: puede haberlo cobrado. Se cuentan 60 s y la reserva del contacto se queda. */
    @Test
    void unaTranscripcionSinRespuestaSeCuentaComoCobrada() {
        transcription.thenAnswer(new TranscriptionPort.Result.Failed(TranscriptionPort.Failure.SIN_RESPUESTA, 1));

        AttentionResult result = service().attend(note());

        assertThat(result).isInstanceOf(AttentionResult.CannedReplied.class);
        assertThat(sent).containsExactly(TEXTS.audioFailed());
        assertThat(usage.businessUsage(NORA.id(), MONTH).voiceCost()).as("60 s").isEqualByComparingTo("0.0144");
        assertThat(quota.contactSeconds(NORA, pseudonym())).isEqualTo(60);
        assertThat(telemetry.of(VoiceTranscription.class)).singleElement().satisfies(event -> {
            assertThat(event.result()).isEqualTo(TranscriptionResult.TRANSCRIPCION_SIN_RESPUESTA);
            assertThat(event.costUsdMicros()).isEqualByComparingTo("16000");
        });
        assertThat(telemetry.of(Attention.class)).singleElement().extracting(Attention::voiceCostUsdMicros)
                .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.BIG_DECIMAL).isEqualByComparingTo("16000");
    }

    /** Si el almacén de los topes no responde, se cierra: ni se descarga ni se transcribe. */
    @Test
    void siElAlmacenFallaAlReservarElAudioRecibeSuTextoSinDescargarse() {
        usage.failAdd = true;

        AttentionResult result = service().attend(note());

        assertThat(result).isInstanceOf(AttentionResult.CannedReplied.class);
        assertThat(sent).containsExactly(TEXTS.audioUnavailable());
        assertThat(downloader.calls()).isEmpty();
        assertThat(telemetry.of(VoiceTranscription.class)).singleElement().extracting(VoiceTranscription::result)
                .isEqualTo(TranscriptionResult.SIN_RESERVA);
        assertThat(telemetry.of(Attention.class)).singleElement().extracting(Attention::reason).isEqualTo(Reason.AUDIO_FALLIDO);
        assertThat(telemetry.of(WhatsAppSend.class)).singleElement().extracting(WhatsAppSend::reason).isEqualTo(SendReason.FIJA_AUDIO_FALLIDO);
    }

    /** Si el almacén falla al ajustar, con la transcripción ya hecha, el cliente se atiende igual y el coste queda marcado. */
    @Test
    void siElAlmacenFallaAlAjustarElClienteSeAtiendeIgual() {
        downloader.note(Duration.ofSeconds(15));
        transcription.whileTranscribing(() -> usage.failVoiceCost = true);

        AttentionResult result = service().attend(note());

        assertThat(result).isEqualTo(new AttentionResult.Replied("claude-vertex"));
        assertThat(telemetry.of(VoiceTranscription.class)).singleElement().satisfies(event -> {
            assertThat(event.result()).isEqualTo(TranscriptionResult.OK);
            assertThat(event.costUsdMicros()).isEqualByComparingTo("4000");
            assertThat(event.costNotAdded()).as("el coste que no llegó a sumarse").isTrue();
        });
        assertThat(usage.businessUsage(NORA.id(), MONTH).voiceCost()).isEqualByComparingTo("0");
    }

    /** Entre el 100 % y el 200 % del presupuesto el audio sí se transcribe: quien pide una persona por audio llega. */
    @Test
    void entreElCienYElDoscientosPorCienDelPresupuestoSiSeTranscribe() {
        usage.addBusinessUsage(NORA.id(), MONTH, 0, new BigDecimal("35"));
        transcription.hearing("Quiero hablar con una persona");

        AttentionResult result = service().attend(note());

        assertThat(result).isInstanceOf(AttentionResult.Delegated.class);
        assertThat(transcription.calls()).hasSize(1);
        assertThat(telemetry.of(Attention.class)).singleElement().extracting(Attention::reason).isEqualTo(Reason.PERSONA);
    }

    /** Si el negocio contesta mientras se transcribe, el asistente calla, pero la nota ya está pagada y contada. */
    @Test
    void laNotaQueSeCallaPorLaPausaYaEstaContada() {
        downloader.note(Duration.ofSeconds(15));
        transcription.whileTranscribing(() -> pauses.extendPause(NORA.id(), pseudonym(), clock.instant().plus(Duration.ofHours(12))));

        AttentionResult result = service().attend(note());

        assertThat(result).isInstanceOf(AttentionResult.Silenced.class);
        assertThat(usage.businessUsage(NORA.id(), MONTH).voiceCost()).isEqualByComparingTo("0.0036");
        assertThat(telemetry.of(Attention.class)).singleElement().extracting(Attention::voiceCostUsdMicros)
                .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.BIG_DECIMAL).isEqualByComparingTo("4000");
    }

    private ContactPseudonym pseudonym() {
        return pseudonymizer.pseudonymOf(NORA.id(), CONTACT);
    }

    private IncomingMessage note() {
        return new IncomingMessage("wamid." + (++sequence), PHONE_NUMBER_ID, CONTACT, MessageType.AUDIO, "", clock.instant(), null,
                OGG, false);
    }

    private IncomingMessage text(String body) {
        return new IncomingMessage("wamid." + (++sequence), PHONE_NUMBER_ID, CONTACT, MessageType.TEXT, body, clock.instant());
    }

    /** El almacén en memoria, que falla donde el test le diga. */
    private static final class FailingUsage extends InMemoryUsageRepository {

        private boolean failAdd;
        private boolean failVoiceCost;

        @Override
        public long add(String key, long delta) {
            if (failAdd) {
                throw new IllegalStateException("almacén caído");
            }
            return super.add(key, delta);
        }

        @Override
        public BusinessMonthlyUsage addBusinessVoiceCost(BusinessId business, YearMonth month, BigDecimal voiceCost) {
            if (failVoiceCost) {
                throw new IllegalStateException("almacén caído");
            }
            return super.addBusinessVoiceCost(business, month, voiceCost);
        }
    }

    private AttendMessageService service() {
        Pricing pricing = new Pricing(Map.of(
                "claude-vertex", new ModelPrice(new BigDecimal("0.10"), BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("0.50"))),
                new BigDecimal("0.90"), Map.of("ES", new MetaRates(MetaRates.Currency.EUR, new BigDecimal("0.0166"),
                        new BigDecimal("0.0166"), new BigDecimal("0.0585"))), 1000);
        CostCalculator costs = new CostCalculator(pricing);
        QuotaLimits limits = new QuotaLimits(30, new BigDecimal("30"), 80);
        return new AttendMessageService(
                new InMemoryProcessedMessageRepository(Duration.ofDays(8), clock),
                pseudonymizer,
                new ConfiguredBusinessRepository(List.of(NORA)),
                pauses,
                new QuotaPolicy(usage, limits, costs),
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
                null,
                voice,
                new VoiceNoteService(voice, downloader, transcription, quota, telemetry, clock));
    }
}
