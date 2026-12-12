package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.application.port.out.WhatsAppSendException;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.AiAttempt;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Attention;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.AttemptResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.BusinessPause;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.MessageKind;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.PauseKind;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.MessageReceived;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Outcome;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaCrossed;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaKind;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Reason;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.ReplyMode;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.SendReason;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.SendResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.WhatsAppSend;
import com.pablocoviza.assistant.application.port.out.BusinessNotifier;
import com.pablocoviza.assistant.application.port.out.ConversationRepository;
import com.pablocoviza.assistant.application.settings.ChainSettings;
import com.pablocoviza.assistant.application.settings.ConversationSettings;
import com.pablocoviza.assistant.application.settings.DemoSettings;
import com.pablocoviza.assistant.application.settings.MetaRates;
import com.pablocoviza.assistant.application.settings.ModelPrice;
import com.pablocoviza.assistant.application.settings.Pricing;
import com.pablocoviza.assistant.application.settings.QuotaLimits;
import com.pablocoviza.assistant.application.settings.ReplySettings;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Origin;
import com.pablocoviza.assistant.application.settings.VoiceSettings;
import com.pablocoviza.assistant.domain.agenda.AgendaSettings;
import com.pablocoviza.assistant.domain.model.AccountDisconnection;
import com.pablocoviza.assistant.domain.model.AccountKind;
import com.pablocoviza.assistant.domain.model.AttentionResult;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.BusinessMonthlyUsage;
import com.pablocoviza.assistant.domain.model.BusinessNotice;
import com.pablocoviza.assistant.domain.model.HandoffReason;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.DemoProfile;
import com.pablocoviza.assistant.domain.model.DisconnectReason;
import com.pablocoviza.assistant.domain.model.Initiator;
import com.pablocoviza.assistant.domain.model.IncomingMessage;
import com.pablocoviza.assistant.domain.model.MessageType;
import com.pablocoviza.assistant.domain.model.OutgoingMessage;
import com.pablocoviza.assistant.driven.memory.ConfiguredBusinessRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryContactPauseRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryDemoLinkRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryDemoProfileRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryConsentRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryContactActivityRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryConversationRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryProcessedMessageRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryUsageRepository;
import com.pablocoviza.assistant.application.service.booking.BookingService;
import com.pablocoviza.assistant.driven.memory.InMemoryAgenda;
import com.pablocoviza.assistant.driven.memory.InMemoryProposalRepository;
import com.pablocoviza.assistant.support.AgendaFixtures;
import com.pablocoviza.assistant.support.FakeAiProvider;
import com.pablocoviza.assistant.support.FakeTelemetry;
import com.pablocoviza.assistant.support.MutableClock;
import com.pablocoviza.assistant.support.TestControls;
import com.pablocoviza.assistant.support.TestPrivacyKeys;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AttendMessageServiceTest {

    private static final String PHONE_NUMBER_ID = "1234567890";
    private static final ContactId CONTACT = new ContactId("34600000001");
    private static final Business BUSINESS = new Business(
            new BusinessId("estudio-nora"), "Estudio Nora", PHONE_NUMBER_ID,
            "Eres el asistente de Estudio Nora.", "Ahora mismo no puedo contestarte, te escribimos en un rato.");
    private static final YearMonth MONTH = YearMonth.of(2026, 10);

    /** Con el negocio base de la demo por contacto: los «demo-…» tienen la clave derivada de la suya. */
    private final Pseudonymizer pseudonymizer = TestPrivacyKeys.pseudonymizerWithDemo(BUSINESS.id(), BUSINESS.id());
    private final MutableClock clock = new MutableClock(Instant.parse("2026-10-14T10:00:00Z"), ZoneId.of("Europe/Madrid"));
    private int usageWrites;
    /** Cuenta las escrituras en el documento mensual del negocio, el más disputado. */
    private final InMemoryUsageRepository usage = new InMemoryUsageRepository() {
        @Override
        public BusinessMonthlyUsage addBusinessUsage(BusinessId business, YearMonth month, long replies, BigDecimal aiCost) {
            usageWrites++;
            return super.addBusinessUsage(business, month, replies, aiCost);
        }
    };
    private final InMemoryContactPauseRepository pauses = new InMemoryContactPauseRepository();
    private final InMemoryContactActivityRepository activity = new InMemoryContactActivityRepository();
    /** Lo que gobierna el negocio desde su panel; el test de los controles caídos lo cambia. */
    private BusinessControls controls = TestControls.inMemory(clock);
    private final InMemoryConversationRepository conversations = new InMemoryConversationRepository(clock);
    private ConversationRepository conversationRepository = conversations;
    private ConversationSettings conversationSettings = new ConversationSettings(Duration.ofHours(24), 8, 600);
    /** El negocio que atiende el servicio; los tests del validador lo cambian por uno con precios y enlace. */
    private Business business = BUSINESS;
    /** La cita, si el negocio tiene agenda; el test de la agenda caída pone una que falla. */
    private BookingService booking;
    /** La demo por contacto; null, como en todos los tests que no hablan de ella. */
    private DemoResolver demos;
    /** Los ajustes de la demo para las cuotas (QuotaPolicy); null sin ella. Los pone demoOn. */
    private DemoSettings demoSettings;
    private final InMemoryDemoProfileRepository demoProfiles = new InMemoryDemoProfileRepository();
    private final InMemoryDemoLinkRepository demoLinks = new InMemoryDemoLinkRepository();
    private final InMemoryProcessedMessageRepository processed = new InMemoryProcessedMessageRepository(Duration.ofDays(8), clock);
    /** Las notas de voz; apagadas, como en todos los tests que no hablan de ellas. */
    private VoiceSettings voice = VoiceSettings.OFF;
    private final List<String> sent = new ArrayList<>();
    private final List<String> businessNotices = new ArrayList<>();
    /** Los mismos avisos, enteros: para mirar el seudónimo que llevan. */
    private final List<BusinessNotice> noticeObjects = new ArrayList<>();
    private BusinessNotifier businessNotifier = (business, notice) -> {
        businessNotices.add(notice.ownerText());
        noticeObjects.add(notice);
    };
    private final List<String> operatorNotices = new ArrayList<>();
    private final List<String> operatorSubjects = new ArrayList<>();
    private final FakeAiProvider claude = new FakeAiProvider("claude-vertex");
    private final FakeAiProvider gemini = new FakeAiProvider("gemini-vertex");
    private final FakeTelemetry telemetry = new FakeTelemetry();
    private WhatsAppSender sender = (business, to, text) -> {
        sent.add(text);
        return Optional.of("wamid.salida." + sent.size());
    };
    private int sequence;

    @Test
    void contestaConLaIaYRegistraElCoste() {
        AttentionResult result = service(limits(30, "30")).attend(text("¿Cuánto cuesta un facial?"));

        assertThat(result).isEqualTo(new AttentionResult.Replied("claude-vertex"));
        assertThat(sent).containsExactly("respuesta de claude-vertex");
        assertThat(usage.businessUsage(BUSINESS.id(), MONTH)).isEqualTo(new BusinessMonthlyUsage(1, new BigDecimal("0.000585")));
        assertThat(usageWrites).isEqualTo(1);
        assertThat(claude.lastRequest().instructions()).startsWith(BUSINESS.instructions());
        assertThat(claude.lastRequest().maxOutputTokens()).isEqualTo(400);
    }

    @Test
    void ignoraUnMensajeRepetido() {
        AttendMessageService service = service(limits(30, "30"));
        IncomingMessage message = text("Hola");

        service.attend(message);
        AttentionResult second = service.attend(message);

        assertThat(second).isInstanceOf(AttentionResult.Ignored.class);
        assertThat(sent).hasSize(1);
    }

    @Test
    void ignoraElReintentoDeMetaSieteDiasDespuesDelTimestampDelMensaje() {
        AttendMessageService service = service(limits(30, "30"));
        IncomingMessage message = text("Hola");

        service.attend(message);
        clock.advance(Duration.ofDays(7));
        AttentionResult retry = service.attend(message);

        assertThat(retry).isInstanceOf(AttentionResult.Ignored.class);
        assertThat(sent).hasSize(1);
    }

    @Test
    void contestaUnMensajeQueLlegaJustoDentroDeLaVentana() {
        IncomingMessage message = text("Hola");
        clock.advance(Duration.ofMinutes(1430));

        assertThat(service(limits(30, "30")).attend(message)).isInstanceOf(AttentionResult.Replied.class);
    }

    @Test
    void pasaAlNegocioUnMensajeFueraDeLaVentanaSinLlamarALaIa() {
        AttendMessageService service = service(limits(30, "30"));
        IncomingMessage message = text("Hola");
        clock.advance(Duration.ofMinutes(1430).plusSeconds(1));

        AttentionResult result = service.attend(message);
        AttentionResult retry = service.attend(message);

        assertThat(result).isEqualTo(new AttentionResult.Delegated("fuera de la ventana"));
        assertThat(retry).isInstanceOf(AttentionResult.Ignored.class);
        assertThat(sent).isEmpty();
        assertThat(claude.calls()).isZero();
        assertThat(businessNotices).hasSize(1).first().asString().contains("retraso");
        // No ha gastado cuota del contacto: el siguiente mensaje es el primero del día.
        assertThat(usage.incrementContactMessages(BUSINESS.id(), pseudonymizer.pseudonymOf(BUSINESS.id(), CONTACT), LocalDate.now(clock))).isEqualTo(1);
    }

    @Test
    void sinTimestampLegibleNoArriesgaLaRespuestaYDescartaLosReenvios() {
        AttendMessageService service = service(limits(30, "30"));
        IncomingMessage message = new IncomingMessage("wamid.sinhora", PHONE_NUMBER_ID, CONTACT, MessageType.TEXT, "Hola", null);

        assertThat(service.attend(message)).isEqualTo(new AttentionResult.Delegated("sin timestamp legible"));
        clock.advance(Duration.ofDays(7));
        assertThat(service.attend(message)).isInstanceOf(AttentionResult.Ignored.class);
        assertThat(sent).isEmpty();
        assertThat(businessNotices).hasSize(1);
    }

    @Test
    void ignoraMensajesDeNumerosNoRegistrados() {
        IncomingMessage message = new IncomingMessage("wamid.x", "999", CONTACT, MessageType.TEXT, "Hola", clock.instant());

        assertThat(service(limits(30, "30")).attend(message)).isInstanceOf(AttentionResult.Ignored.class);
        assertThat(sent).isEmpty();
    }

    @Test
    void siFallanTodosLosModelosMandaLaRespuestaFijaYAvisaAlNegocio() {
        claude.failing();
        gemini.failing();

        AttentionResult result = service(limits(30, "30")).attend(text("Hola"));

        assertThat(result).isInstanceOf(AttentionResult.CannedReplied.class);
        assertThat(sent).containsExactly(BUSINESS.fallbackReply());
        assertThat(businessNotices).singleElement().asString()
                .contains("no ha podido contestar")
                .doesNotContain(CONTACT.phoneNumber());
    }

    @Test
    void conLaIaCaidaAvisaUnaVezPorHoraNoUnaPorMensaje() {
        claude.failing();
        gemini.failing();
        AttendMessageService service = service(limits(30, "30"));

        service.attend(text("1"));
        service.attend(text("2"));
        clock.advance(Duration.ofMinutes(10));
        service.attend(text("3"));
        assertThat(businessNotices).hasSize(1);
        assertThat(sent).hasSize(3);

        clock.advance(Duration.ofHours(1));
        service.attend(text("4"));
        assertThat(businessNotices).hasSize(2);
    }

    @Test
    void usaElSegundoModeloSiElPrimeroCae() {
        claude.failing();

        assertThat(service(limits(30, "30")).attend(text("Hola")))
                .isEqualTo(new AttentionResult.Replied("gemini-vertex"));
    }

    @Test
    void dejaDeContestarAlPasarElLimiteYAvisaUnaSolaVez() {
        AttendMessageService service = service(limits(2, "30"));

        service.attend(text("1"));
        service.attend(text("2"));
        AttentionResult third = service.attend(text("3"));
        service.attend(text("4"));

        assertThat(third).isInstanceOf(AttentionResult.Silenced.class);
        assertThat(sent).hasSize(2);
        assertThat(businessNotices).hasSize(1);
    }

    @Test
    void conElPresupuestoAgotadoPideRespuestasCortas() {
        usage.addBusinessUsage(BUSINESS.id(), MONTH, 0, new BigDecimal("30"));

        service(limits(30, "30")).attend(text("Hola"));

        assertThat(claude.lastRequest().maxOutputTokens()).isEqualTo(150);
    }

    @Test
    void avisaAlOperadorAl80YAl100PorCientoUnaVezCadaUno() {
        AttendMessageService service = service(limits(30, "0.001"));

        service.attend(text("1")); // 0,000585: por debajo del 80 %
        service.attend(text("2")); // 0,00117: pasa el 100 %
        service.attend(text("3"));

        assertThat(operatorNotices).hasSize(1).first().asString().contains("agotado");
        assertThat(operatorSubjects).as("el asunto del presupuesto es el de siempre").containsExactly("Presupuesto de Estudio Nora");
    }

    @Test
    void elAvisoDel80PorCientoSaleAntesQueElDel100() {
        // Tope duro al 200 %: con este presupuesto, la segunda respuesta (167 %) pasaría el de 150 %.
        AttendMessageService service = service(new QuotaLimits(30, new BigDecimal("0.0007"), 80, 200));

        service.attend(text("1")); // 0,000585 de 0,0007: 83 %
        service.attend(text("2"));

        assertThat(operatorNotices).hasSize(2);
        assertThat(operatorNotices.get(0)).doesNotContain("agotado");
        assertThat(operatorNotices.get(1)).contains("agotado");
    }

    @Test
    void pasadoElTopeDuroContestaConLaRespuestaFijaSinIaYAvisaUnaVez() {
        usage.addBusinessUsage(BUSINESS.id(), MONTH, 0, new BigDecimal("45"));
        AttendMessageService service = service(limits(30, "30"));

        AttentionResult first = service.attend(text("Hola"));
        service.attend(text("¿Sigues ahí?"));

        assertThat(first).isEqualTo(new AttentionResult.CannedReplied("tope de presupuesto"));
        assertThat(claude.calls()).isZero();
        assertThat(sent).containsExactly(BUSINESS.fallbackReply(), BUSINESS.fallbackReply());
        assertThat(businessNotices).singleElement().asString().contains("límite de inteligencia artificial");
        assertThat(operatorNotices).singleElement().asString().contains("Tope duro");
        // Se cruzan los tres umbrales, pero al negocio y al operador solo les llega el de corte.
        assertThat(telemetry.of(QuotaCrossed.class)).extracting(QuotaCrossed::kind)
                .containsExactly(QuotaKind.PRESUPUESTO_80, QuotaKind.PRESUPUESTO_100, QuotaKind.PRESUPUESTO_CORTE);
        assertThat(telemetry.of(Attention.class)).extracting(Attention::reason)
                .containsExactly(Reason.PRESUPUESTO_AGOTADO, Reason.PRESUPUESTO_AGOTADO);
    }

    @Test
    void justoPorDebajoDelTopeDuroSigueUsandoLaIaEnModoCorto() {
        usage.addBusinessUsage(BUSINESS.id(), MONTH, 0, new BigDecimal("44.99"));

        assertThat(service(limits(30, "30")).attend(text("Hola"))).isInstanceOf(AttentionResult.Replied.class);
        assertThat(claude.lastRequest().maxOutputTokens()).isEqualTo(150);
    }

    @Test
    void elAvisoDeIaVaSoloEnLaPrimeraRespuestaACadaContacto() {
        AttendMessageService service = service(limits(30, "30"), replySettings(
                "Hola, te contesta el asistente de {negocio}. Soy una inteligencia artificial, no una persona.", null));

        service.attend(text("Hola"));
        service.attend(text("¿Y el precio?"));

        assertThat(sent.get(0)).startsWith("Hola, te contesta el asistente de Estudio Nora. Soy una inteligencia"
                + " artificial, no una persona.\n\n");
        assertThat(sent.get(1)).doesNotContain("inteligencia artificial");
        assertThat(telemetry.of(Attention.class)).extracting(Attention::aiNotice).containsExactly(true, false);
    }

    /** I14: si el primer envío falla, el aviso va en la siguiente respuesta que sí sale (staging, 23/10/2026). */
    @Test
    void siFallaElEnvioElAvisoDeIaSaleEnLaSiguienteRespuesta() {
        boolean[] failed = {false};
        sender = (business, to, text) -> {
            if (!failed[0]) {
                failed[0] = true;
                throw new WhatsAppSendException(WhatsAppSendException.Kind.ERROR_CLIENTE, 190, null);
            }
            sent.add(text);
            return Optional.of("wamid.salida." + sent.size());
        };
        AttendMessageService service = service(limits(30, "30"), replySettings(
                "Hola, te contesta el asistente de {negocio}. Soy una inteligencia artificial, no una persona.", null));

        assertThatThrownBy(() -> service.attend(text("Hola"))).isInstanceOf(WhatsAppSendException.class);
        service.attend(text("¿Hay alguien?"));
        service.attend(text("¿Y el precio?"));

        assertThat(sent).hasSize(2);
        assertThat(sent.get(0)).startsWith("Hola, te contesta el asistente de Estudio Nora. Soy una inteligencia"
                + " artificial, no una persona.\n\n");
        assertThat(sent.get(1)).doesNotContain("inteligencia artificial");
        assertThat(telemetry.of(Attention.class)).extracting(Attention::aiNotice).containsExactly(false, true, false);
    }

    @Test
    void pideDisculpasSoloSiElMensajeLlevaEsperando15MinutosOMas() {
        AttendMessageService service = service(limits(30, "30"), replySettings(null, "Perdona la espera."));
        IncomingMessage late = new IncomingMessage("wamid.tarde", PHONE_NUMBER_ID, CONTACT, MessageType.TEXT, "Hola",
                clock.instant().minus(Duration.ofMinutes(15)));
        IncomingMessage onTime = new IncomingMessage("wamid.atiempo", PHONE_NUMBER_ID, CONTACT, MessageType.TEXT, "Hola",
                clock.instant().minus(Duration.ofMinutes(14)));

        service.attend(late);
        service.attend(onTime);

        assertThat(sent.get(0)).startsWith("Perdona la espera.\n\n");
        assertThat(sent.get(1)).doesNotContain("Perdona");
    }

    @Test
    void aLosAudiosLesContestaConLaRespuestaFijaSinLlamarALaIa() {
        IncomingMessage audio = new IncomingMessage("wamid.audio", PHONE_NUMBER_ID, CONTACT, MessageType.AUDIO, "", clock.instant());

        AttentionResult result = service(limits(30, "30")).attend(audio);

        assertThat(result).isInstanceOf(AttentionResult.CannedReplied.class);
        assertThat(sent).containsExactly("Ahora mismo solo leo mensajes escritos. ¿Me lo escribes?");
        assertThat(claude.calls()).isZero();
    }

    /**
     * Meta no pudo descargar lo que mandó el cliente (131052) y no es un audio: con la voz encendida se le dice, con un
     * texto que vale para cualquier medio (docs/voz/03-diseno.md, 3.3).
     */
    @Test
    void conLaVozEncendidaUnMedioQueMetaNoPudoDescargarRecibeSuRespuestaFija() {
        voice = VoiceSettings.on();

        AttentionResult result = service(limits(30, "30")).attend(mediaFailed(MessageType.UNSUPPORTED));

        assertThat(result).isEqualTo(new AttentionResult.CannedReplied("medio fallido"));
        assertThat(sent).containsExactly("No he podido abrir lo que me has mandado. ¿Me lo reenvías o me lo escribes?");
        assertThat(claude.calls()).isZero();
        assertThat(telemetry.of(Attention.class)).singleElement().satisfies(attention -> {
            assertThat(attention.outcome()).isEqualTo(Outcome.FIJA);
            assertThat(attention.reason()).isEqualTo(Reason.MEDIO_FALLIDO);
            assertThat(attention.origin()).as("no es un audio").isEqualTo(Origin.TEXTO);
            assertThat(attention.voiceCostUsdMicros()).isEqualByComparingTo("0");
        });
        assertThat(telemetry.of(WhatsAppSend.class)).singleElement().extracting(WhatsAppSend::reason)
                .isEqualTo(SendReason.FIJA_MEDIO_FALLIDO);
        assertThat(usage.businessUsage(BUSINESS.id(), MONTH).replies()).as("cuenta como una respuesta del mes").isEqualTo(1);
    }

    @Test
    void conLaVozApagadaUnMedioQueMetaNoPudoDescargarRecibeLaRespuestaDeHoy() {
        AttentionResult result = service(limits(30, "30")).attend(mediaFailed(MessageType.UNSUPPORTED));

        assertThat(result).isEqualTo(new AttentionResult.CannedReplied("tipo no soportado: UNSUPPORTED"));
        assertThat(sent).containsExactly("Ahora mismo solo leo mensajes escritos. ¿Me lo escribes?");
        assertThat(telemetry.of(Attention.class)).singleElement().extracting(Attention::reason).isEqualTo(Reason.TIPO_NO_SOPORTADO);
        assertThat(telemetry.of(WhatsAppSend.class)).singleElement().extracting(WhatsAppSend::reason)
                .isEqualTo(SendReason.FIJA_TIPO_NO_SOPORTADO);
    }

    /** El corte de presupuesto va antes, como hoy: el medio fallido recibe la respuesta fija del negocio. */
    @Test
    void conElPresupuestoCortadoUnMedioFallidoRecibeLaRespuestaDelNegocio() {
        voice = VoiceSettings.on();
        usage.addBusinessUsage(BUSINESS.id(), MONTH, 0, new BigDecimal("60"));

        AttentionResult result = service(limits(30, "30")).attend(mediaFailed(MessageType.UNSUPPORTED));

        assertThat(result).isEqualTo(new AttentionResult.CannedReplied("tope de presupuesto"));
        assertThat(sent).containsExactly(BUSINESS.fallbackReply());
    }

    /** Un texto que llegara con ese error tiene texto que contestar: sigue a la IA, como cualquier otro. */
    @Test
    void unTextoQueLlegaConElErrorDeMedioSeContestaComoUnTexto() {
        voice = VoiceSettings.on();

        AttentionResult result = service(limits(30, "30")).attend(new IncomingMessage("wamid.texto-con-error",
                PHONE_NUMBER_ID, CONTACT, MessageType.TEXT, "¿Cuánto cuesta un facial?", clock.instant(), null, null, true));

        assertThat(result).isEqualTo(new AttentionResult.Replied("claude-vertex"));
    }

    private IncomingMessage mediaFailed(MessageType type) {
        return new IncomingMessage("wamid." + (++sequence), PHONE_NUMBER_ID, CONTACT, type, "", clock.instant(), null, null,
                true);
    }

    @Test
    void siFallaElEnvioElCosteDeIaQuedaRegistrado() {
        sender = (business, to, text) -> {
            throw new IllegalStateException("WhatsApp caído");
        };

        assertThatThrownBy(() -> service(limits(30, "30")).attend(text("Hola")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(usage.businessUsage(BUSINESS.id(), MONTH)).isEqualTo(new BusinessMonthlyUsage(0, new BigDecimal("0.000585")));
    }

    // Resiliencia (revisión del 29/10/2026): un mensaje que no se ha podido atender no se pierde en silencio.

    /**
     * Meta no reintenta el mensaje: si la atención falla (aquí, el envío), el negocio recibe un aviso para contestarlo
     * él, uno por hora aunque fallen varios; el error sigue saliendo para que quede en el log y en la alerta.
     */
    @Test
    void siFallaLaAtencionElNegocioRecibeUnAvisoDeMensajeSinAtenderUnoPorHora() {
        sender = (business, to, text) -> {
            throw new IllegalStateException("WhatsApp caído");
        };
        AttendMessageService service = service(limits(30, "30"));

        assertThatThrownBy(() -> service.attend(text("Hola"))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.attend(text("¿Sigues ahí?"))).isInstanceOf(IllegalStateException.class);

        assertThat(businessNotices).singleElement().asString()
                .contains("no ha podido atender un mensaje", "contéstale tú");
        assertThat(noticeObjects).singleElement()
                .isEqualTo(new BusinessNotice.MessageUnattended(pseudonymizer.pseudonymOf(BUSINESS.id(), CONTACT)));
        assertThat(telemetry.of(Attention.class)).as("un atencion por mensaje (I12)").hasSize(2);

        clock.advance(Duration.ofHours(1));
        assertThatThrownBy(() -> service.attend(text("Hola?"))).isInstanceOf(IllegalStateException.class);
        assertThat(businessNotices).hasSize(2);
    }

    /** En salud, el aviso de sin atender tampoco lleva el seudónimo (I10). */
    @Test
    void elAvisoDeSinAtenderEnSaludVaSinSeudonimo() {
        sender = (business, to, text) -> {
            throw new IllegalStateException("WhatsApp caído");
        };

        assertThatThrownBy(() -> service(limits(30, "30")).attend(text("Estoy embarazada, ¿puedo hacerme la keratina?")))
                .isInstanceOf(IllegalStateException.class);

        assertThat(noticeObjects).last().isEqualTo(new BusinessNotice.MessageUnattended(null));
        assertThat(onlyAttention().contact()).isNull();
    }

    /** Si el aviso al negocio falla también, el error que se ve es el de la atención, no el del correo. */
    @Test
    void siElAvisoDeSinAtenderFallaElErrorQueSeVeEsElDeLaAtencion() {
        sender = (business, to, text) -> {
            throw new IllegalStateException("WhatsApp caído");
        };
        businessNotifier = (business, notice) -> {
            throw new IllegalStateException("correo caído");
        };

        assertThatThrownBy(() -> service(limits(30, "30")).attend(text("Hola")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("WhatsApp caído");
    }

    /** Si la atención va bien no hay aviso de sin atender: solo se avisa cuando el cliente se queda sin nada. */
    @Test
    void sinFalloNoHayAvisoDeSinAtender() {
        service(limits(30, "30")).attend(text("Hola"));

        assertThat(noticeObjects).noneMatch(notice -> notice instanceof BusinessNotice.MessageUnattended);
    }

    /**
     * El traspaso (PERSONA, queja, malas formas) queda también como consulta pendiente en el panel, por si el correo
     * no llega: el negocio la ve ahí con el teléfono para contestar. En salud no se guarda nada de ese mensaje (I10).
     */
    @Test
    void elTraspasoQuedaComoConsultaPendienteEnElPanelSalvoEnSalud() {
        AttendMessageService service = service(limits(30, "30"));

        service.attend(text("persona"));
        service.attend(new IncomingMessage("wamid.salud", PHONE_NUMBER_ID, new ContactId("34600000002"), MessageType.TEXT,
                "Estoy embarazada, ¿puedo hacerme la keratina?", clock.instant()));

        assertThat(telemetry.of(Attention.class)).extracting(Attention::reason).containsExactly(Reason.PERSONA, Reason.SALUD);
        assertThat(controls.questions().pending(BUSINESS.id())).singleElement().satisfies(question -> {
            assertThat(question.contact()).isEqualTo(pseudonymizer.pseudonymOf(BUSINESS.id(), CONTACT));
            assertThat(question.phone()).isEqualTo(CONTACT);
            assertThat(question.status()).isEqualTo(com.pablocoviza.assistant.domain.model.PendingQuestion.Status.PENDIENTE);
        });
    }

    /** Si no se puede apuntar la consulta del traspaso, el cliente recibe su texto igual: el panel es un refuerzo. */
    @Test
    void siNoSePuedeApuntarLaConsultaDelTraspasoElClienteRecibeSuTextoIgual() {
        controls = new BusinessControls(controls.excluded(), controls.pauses(),
                new com.pablocoviza.assistant.driven.memory.InMemoryPendingQuestionRepository() {
                    @Override
                    public void create(com.pablocoviza.assistant.domain.model.PendingQuestion question) {
                        throw new IllegalStateException("Firestore caído");
                    }
                }, controls.learned(), controls.disconnections());

        AttentionResult result = service(limits(30, "30")).attend(text("persona"));

        assertThat(result).isEqualTo(new AttentionResult.Delegated("el cliente pide una persona"));
        assertThat(sent).hasSize(1);
    }

    // Telemetría: exactamente un atencion por mensaje, con su resultado y motivo (invariante I12).

    @Test
    void unaRespuestaDeLaIaEmiteSusEventosEnOrden() {
        service(limits(30, "30")).attend(text("¿Cuánto cuesta un facial?"));

        assertThat(telemetry.events()).extracting(e -> e.getClass().getSimpleName())
                .containsExactly("MessageReceived", "AiAttempt", "WhatsAppSend", "Attention");
        Attention attention = onlyAttention();
        assertThat(attention.outcome()).isEqualTo(Outcome.RESPONDIDO);
        assertThat(attention.reason()).isEqualTo(Reason.IA);
        assertThat(attention.link()).isEqualTo(1);
        assertThat(attention.provider()).isEqualTo("claude-vertex");
        assertThat(attention.mode()).isEqualTo(ReplyMode.NORMAL);
        assertThat(attention.aiAttempts()).isEqualTo(1);
        assertThat(attention.monthReplies()).isEqualTo(1);
        assertThat(attention.latencyMs()).isZero();
        // 5.000 × 0,10 $ + 300 × 0,50 $ por millón.
        assertThat(attention.aiCostUsdMicros()).isEqualByComparingTo("650");
        WhatsAppSend send = telemetry.of(WhatsAppSend.class).getFirst();
        assertThat(send.result()).isEqualTo(SendResult.ACEPTADO);
        assertThat(send.outgoingRef()).isEqualTo(pseudonymizer.messageRef("wamid.salida.1"));
        assertThat(send.contact()).isEqualTo(attention.contact()).isNotNull();
    }

    @Test
    void elReenvioYElNumeroNoRegistradoEmitenSuAtencion() {
        AttendMessageService service = service(limits(30, "30"));
        IncomingMessage message = text("Hola");
        service.attend(message);
        telemetry.clear();

        service.attend(message);
        service.attend(new IncomingMessage("wamid.otro", "999", CONTACT, MessageType.TEXT, "Hola", clock.instant()));

        assertThat(telemetry.of(Attention.class)).extracting(Attention::outcome, Attention::reason, Attention::business)
                .containsExactly(
                        tuple(Outcome.IGNORADO, Reason.DUPLICADO, null),
                        tuple(Outcome.IGNORADO, Reason.NUMERO_NO_REGISTRADO, null));
        assertThat(telemetry.of(MessageReceived.class)).extracting(MessageReceived::duplicate).containsExactly(true, false);
    }

    @Test
    void fueraDeVentanaYSinTimestampSonTraspasos() {
        AttendMessageService service = service(limits(30, "30"));
        IncomingMessage late = text("Hola");
        clock.advance(Duration.ofHours(30));
        service.attend(late);
        service.attend(new IncomingMessage("wamid.sinhora", PHONE_NUMBER_ID, CONTACT, MessageType.TEXT, "Hola", null));

        assertThat(telemetry.of(Attention.class)).extracting(Attention::outcome, Attention::reason).containsExactly(
                tuple(Outcome.TRASPASO, Reason.FUERA_DE_VENTANA),
                tuple(Outcome.TRASPASO, Reason.SIN_TIMESTAMP));
        // 30 h no caben en 8 dígitos: se satura para no parecer un teléfono en los logs.
        assertThat(telemetry.of(MessageReceived.class).getFirst().webhookDelayMs()).isEqualTo(99_999_999L);
        assertThat(telemetry.of(MessageReceived.class).get(1).webhookDelayMs()).isNull();
    }

    @Test
    void elLimiteDiarioSilenciaYEmiteLaCuotaUnaVez() {
        AttendMessageService service = service(limits(1, "30"));

        service.attend(text("1"));
        service.attend(text("2"));
        service.attend(text("3"));

        assertThat(telemetry.of(Attention.class)).extracting(Attention::outcome)
                .containsExactly(Outcome.RESPONDIDO, Outcome.SILENCIADO, Outcome.SILENCIADO);
        assertThat(telemetry.of(QuotaCrossed.class)).singleElement().satisfies(q -> {
            assertThat(q.kind()).isEqualTo(QuotaKind.CONTACTO_DIARIO);
            assertThat(q.value()).isEqualByComparingTo("2");
            assertThat(q.threshold()).isEqualByComparingTo("1");
        });
    }

    @Test
    void conTodosLosModelosCaidosEmiteCadaIntentoYLaFija() {
        claude.failing();
        gemini.failing();

        service(limits(30, "30")).attend(text("Hola"));

        assertThat(telemetry.of(AiAttempt.class)).extracting(AiAttempt::provider, AiAttempt::attempt, AiAttempt::result)
                .containsExactly(
                        tuple("claude-vertex", 1, AttemptResult.ERROR),
                        tuple("claude-vertex", 2, AttemptResult.ERROR),
                        tuple("gemini-vertex", 1, AttemptResult.ERROR));
        Attention attention = onlyAttention();
        assertThat(attention.outcome()).isEqualTo(Outcome.FIJA);
        assertThat(attention.reason()).isEqualTo(Reason.IA_CAIDA);
        assertThat(attention.aiAttempts()).isEqualTo(3);
        assertThat(attention.link()).isNull();
        assertThat(telemetry.of(WhatsAppSend.class)).extracting(WhatsAppSend::reason).containsExactly(SendReason.FIJA_IA_CAIDA);
    }

    @Test
    void unAudioEsUnaFijaSinIntentosDeIa() {
        service(limits(30, "30")).attend(
                new IncomingMessage("wamid.audio", PHONE_NUMBER_ID, CONTACT, MessageType.AUDIO, "", clock.instant()));

        assertThat(telemetry.of(AiAttempt.class)).isEmpty();
        assertThat(onlyAttention().reason()).isEqualTo(Reason.TIPO_NO_SOPORTADO);
        assertThat(telemetry.of(MessageReceived.class).getFirst().kind()).isEqualTo(MessageKind.AUDIO);
    }

    @Test
    void siFallaElEnvioEmiteElErrorYLaAtencionIgualmente() {
        sender = (business, to, text) -> {
            throw new WhatsAppSendException(WhatsAppSendException.Kind.ERROR_CLIENTE, 131047, null);
        };

        assertThatThrownBy(() -> service(limits(30, "30")).attend(text("Hola")))
                .isInstanceOf(WhatsAppSendException.class);

        assertThat(telemetry.of(WhatsAppSend.class)).singleElement().satisfies(send -> {
            assertThat(send.result()).isEqualTo(SendResult.ERROR_CLIENTE);
            assertThat(send.metaErrorCode()).isEqualTo(131047);
            assertThat(send.outgoingRef()).isNull();
        });
        Attention attention = onlyAttention();
        assertThat(attention.reason()).isEqualTo(Reason.ERROR);
        assertThat(attention.errorClass()).isEqualTo(WhatsAppSendException.class.getName());
        assertThat(attention.aiCostUsdMicros()).isEqualByComparingTo("650");
    }

    @Test
    void losUmbralesDePresupuestoEmitenSuCuota() {
        AttendMessageService service = service(limits(30, "0.001"));

        service.attend(text("1"));
        service.attend(text("2"));

        assertThat(telemetry.of(QuotaCrossed.class)).extracting(QuotaCrossed::kind)
                .containsExactly(QuotaKind.PRESUPUESTO_80, QuotaKind.PRESUPUESTO_100);
    }

    // --- El negocio contesta a mano (coexistencia) ---

    private void pauseContactFor(Duration duration) {
        pauses.extendPause(BUSINESS.id(), pseudonymizer.pseudonymOf(BUSINESS.id(), CONTACT), clock.instant().plus(duration));
    }

    @Test
    void conUnaPausaActivaElMensajeSeProcesaPeroNoSeContesta() {
        pauseContactFor(Duration.ofHours(12));
        AttendMessageService service = service(limits(30, "30"), replySettings("Soy el asistente de {negocio}.", null));

        AttentionResult result = service.attend(text("¿Tenéis hueco hoy?"));

        assertThat(result).isEqualTo(new AttentionResult.Silenced("el negocio contesta a mano"));
        assertThat(sent).isEmpty();
        assertThat(claude.calls()).isZero();
        assertThat(usageWrites).isZero();
        assertThat(businessNotices).isEmpty();
        assertThat(operatorNotices).isEmpty();
        Attention attention = onlyAttention();
        assertThat(attention.outcome()).isEqualTo(Outcome.SILENCIADO);
        assertThat(attention.reason()).isEqualTo(Reason.PAUSA_NEGOCIO);
        assertThat(attention.aiAttempts()).isZero();
        assertThat(telemetry.of(MessageReceived.class)).hasSize(1);
        assertThat(telemetry.of(WhatsAppSend.class)).isEmpty();
        assertThat(telemetry.of(BusinessPause.class)).singleElement().satisfies(pause -> {
            assertThat(pause.kind()).isEqualTo(PauseKind.MENSAJE_SILENCIADO);
            assertThat(pause.until()).isEqualTo(clock.instant().plus(Duration.ofHours(12)));
            assertThat(pause.messageRef()).isEqualTo(attention.messageRef());
            assertThat(pause.contact()).isEqualTo(attention.contact());
        });
    }

    @Test
    void elAvisoDeIaNoSeGastaMientrasElNegocioContesta() {
        AttendMessageService service = service(limits(30, "30"), replySettings("Soy el asistente de {negocio}.", null));
        pauseContactFor(Duration.ofHours(1));
        service.attend(text("Hola"));

        clock.advance(Duration.ofHours(1));
        service.attend(text("¿Sigues ahí?"));

        assertThat(sent).singleElement().asString().startsWith("Soy el asistente de Estudio Nora.");
    }

    @Test
    void laPausaSeAcabaSola() {
        AttendMessageService service = service(limits(30, "30"));
        pauseContactFor(Duration.ofHours(12));

        assertThat(service.attend(text("Hola"))).isInstanceOf(AttentionResult.Silenced.class);
        clock.advance(Duration.ofHours(12).minusSeconds(1));
        assertThat(service.attend(text("Hola otra vez"))).isInstanceOf(AttentionResult.Silenced.class);
        clock.advance(Duration.ofSeconds(1));
        assertThat(service.attend(text("¿Hay alguien?"))).isEqualTo(new AttentionResult.Replied("claude-vertex"));

        assertThat(sent).hasSize(1);
        assertThat(telemetry.of(BusinessPause.class)).hasSize(2);
    }

    @Test
    void laPausaEsDeUnContactoNoDeTodoElNegocio() {
        pauseContactFor(Duration.ofHours(12));
        IncomingMessage other = new IncomingMessage("wamid.otro", PHONE_NUMBER_ID, new ContactId("34600000002"),
                MessageType.TEXT, "Hola", clock.instant());

        assertThat(service(limits(30, "30")).attend(other)).isInstanceOf(AttentionResult.Replied.class);
    }

    @Test
    void unReenvioDeMetaDuranteLaPausaSigueSiendoUnDuplicado() {
        pauseContactFor(Duration.ofHours(12));
        AttendMessageService service = service(limits(30, "30"));
        IncomingMessage message = text("Hola");

        service.attend(message);
        AttentionResult retry = service.attend(message);

        assertThat(retry).isEqualTo(new AttentionResult.Ignored("duplicado"));
        assertThat(telemetry.of(BusinessPause.class)).hasSize(1);
    }

    @Test
    void duranteLaPausaLosMensajesSiguenContandoParaLaCuotaDelContacto() {
        AttendMessageService service = service(limits(2, "30"));
        pauseContactFor(Duration.ofHours(1));
        service.attend(text("1"));
        service.attend(text("2"));
        clock.advance(Duration.ofHours(1));

        // Pasada la pausa, el tercero del día ya supera el límite de 2: la cuota no se saltó.
        AttentionResult third = service.attend(text("3"));

        assertThat(third).isEqualTo(new AttentionResult.Silenced("límite diario del contacto"));
        assertThat(sent).isEmpty();
    }

    @Test
    void conLaPausaActivaTampocoSeMandaLaRespuestaFijaDelTopeDePresupuesto() {
        usage.addBusinessUsage(BUSINESS.id(), MONTH, 0, new BigDecimal("5000"));
        pauseContactFor(Duration.ofHours(12));

        AttentionResult result = service(limits(30, "30")).attend(text("Hola"));

        assertThat(result).isInstanceOf(AttentionResult.Silenced.class);
        assertThat(sent).isEmpty();
        assertThat(businessNotices).isEmpty();
        assertThat(operatorNotices).isEmpty();
    }

    @Test
    void conLaPausaActivaTampocoSeContestaAUnAudio() {
        pauseContactFor(Duration.ofHours(12));
        IncomingMessage audio = new IncomingMessage("wamid.audio", PHONE_NUMBER_ID, CONTACT, MessageType.AUDIO, "", clock.instant());

        assertThat(service(limits(30, "30")).attend(audio)).isInstanceOf(AttentionResult.Silenced.class);
        assertThat(sent).isEmpty();
    }

    @Test
    void siElNegocioContestaMientrasLaIaPiensaLaRespuestaYaNoSeManda() {
        FakeAiProvider slow = new FakeAiProvider("claude-vertex") {
            @Override
            public com.pablocoviza.assistant.domain.model.AiResponse generate(com.pablocoviza.assistant.domain.model.AiRequest request) {
                pauseContactFor(Duration.ofHours(12)); // el negocio escribe desde su app mientras la IA genera
                return super.generate(request);
            }
        };

        AttentionResult result = serviceWith(slow, limits(30, "30")).attend(text("Hola"));

        assertThat(result).isInstanceOf(AttentionResult.Silenced.class);
        assertThat(sent).isEmpty();
        Attention attention = onlyAttention();
        assertThat(attention.reason()).isEqualTo(Reason.PAUSA_NEGOCIO);
        assertThat(attention.aiAttempts()).isEqualTo(1);
        assertThat(attention.aiCostUsdMicros()).isEqualByComparingTo("650");
        assertThat(telemetry.of(BusinessPause.class)).singleElement().extracting(BusinessPause::kind)
                .isEqualTo(PauseKind.MENSAJE_SILENCIADO);
        // La IA se gastó aunque no se mandara: el coste cuenta en el mes, sin sumar respuestas.
        assertThat(usage.businessUsage(BUSINESS.id(), MONTH)).isEqualTo(new BusinessMonthlyUsage(0, new BigDecimal("0.000585")));
    }

    @Test
    void recuerdaElWamidDeSusRespuestasParaNoConfundirSuEcoConUnMensajeDelNegocio() {
        service(limits(30, "30")).attend(text("Hola"));

        assertThat(processed.isRegistered(pseudonymizer.messageRef("wamid.salida.1"))).isTrue();
        assertThat(processed.isRegistered(pseudonymizer.messageRef("wamid.salida.2"))).isFalse();
    }

    @Test
    void siNoSePuedeRecordarElWamidSalienteLaRespuestaYaMandadaNoSeTumba() {
        InMemoryProcessedMessageRepository failing = new InMemoryProcessedMessageRepository(Duration.ofDays(8), clock) {
            @Override
            public boolean registerIfNew(String messageRef, Instant sentAt) {
                if (messageRef.equals(pseudonymizer.messageRef("wamid.salida.1"))) {
                    throw new IllegalStateException("Firestore caído");
                }
                return super.registerIfNew(messageRef, sentAt);
            }
        };

        AttentionResult result = serviceWith(claude, limits(30, "30"), failing).attend(text("Hola"));

        assertThat(result).isInstanceOf(AttentionResult.Replied.class);
    }

    /**
     * PERSONA: el texto fijo al cliente (con el aviso de IA si es su primer mensaje), la pausa del negocio con ese
     * contacto, un aviso al negocio y un solo evento atencion, traspaso por persona. Sin llamar a la IA.
     */
    @Test
    void quienEscribePersonaRecibeElTextoFijoYElAsistenteSeCallaConEl() {
        AttendMessageService service = service(limits(30, "30"), replySettings("Hola, soy la IA de {negocio}.", null));

        AttentionResult result = service.attend(text("persona"));

        assertThat(result).isEqualTo(new AttentionResult.Delegated("el cliente pide una persona"));
        // Sin horario en la ficha, el texto de T1 tal cual: sin hora.
        assertThat(sent).containsExactly("Hola, soy la IA de Estudio Nora.\n\n"
                + ReplySettings.DEFAULT_HANDOFF_REPLY.replace("{negocio}", "Estudio Nora").replace("{cuando}", ""));
        assertThat(sent.getFirst()).endsWith("para que te conteste una persona. Hasta entonces no te contesto yo por aquí.");
        assertThat(claude.lastRequest()).isNull();
        assertThat(businessNotices).containsExactly(new com.pablocoviza.assistant.domain.model.BusinessNotice
                .HandoffRequested(null).ownerText());
        assertThat(pauses.pausedUntil(BUSINESS.id(), pseudonymizer.pseudonymOf(BUSINESS.id(), CONTACT)))
                .contains(clock.instant().plus(Business.DEFAULT_SILENCE));
        Attention attention = onlyAttention();
        assertThat(attention.outcome()).isEqualTo(Outcome.TRASPASO);
        assertThat(attention.reason()).isEqualTo(Reason.PERSONA);
        assertThat(attention.aiNotice()).isTrue();
        assertThat(telemetry.of(WhatsAppSend.class)).extracting(WhatsAppSend::reason).containsExactly(SendReason.FIJA_PERSONA);

        // Lo que escriba después no lo contesta la IA: el negocio está al cargo.
        AttentionResult next = service.attend(text("¿Y el precio?"));
        assertThat(next).isInstanceOf(AttentionResult.Silenced.class);
        assertThat(sent).hasSize(1);
    }

    /** Con puntuación, acentos o mayúsculas también (la tabla entera de frases está en HandoffDetectorTest). */
    @Test
    void personaSeEntiendeConPuntuacionYAcentos() {
        service(limits(30, "30")).attend(text("¡PERSONA!"));

        assertThat(telemetry.of(Attention.class)).extracting(Attention::reason).containsExactly(Reason.PERSONA);
    }

    /** Mientras dura la pausa, un segundo PERSONA ni se contesta ni repite el aviso al negocio. */
    @Test
    void trasPedirPersonaElAsistenteCallaYNoRepiteElAviso() {
        AttendMessageService service = service(limits(30, "30"));

        service.attend(text("persona"));
        clock.advance(Duration.ofHours(1));
        AttentionResult again = service.attend(text("persona"));

        assertThat(again).isInstanceOf(AttentionResult.Silenced.class);
        assertThat(sent).hasSize(1);
        assertThat(businessNotices).hasSize(1);
    }

    /** PERSONA funciona aunque el presupuesto esté cortado: no gasta IA, y es la vía a una persona que exige Meta. */
    @Test
    void personaFuncionaConElPresupuestoCortado() {
        usage.addBusinessUsage(BUSINESS.id(), MONTH, 0, new BigDecimal("45"));
        AttendMessageService service = service(limits(30, "30"));

        AttentionResult result = service.attend(text("Persona."));

        assertThat(result).isInstanceOf(AttentionResult.Delegated.class);
        assertThat(sent).singleElement().asString().contains("una persona");
    }

    private Attention onlyAttention() {
        assertThat(telemetry.of(Attention.class)).hasSize(1);
        return telemetry.of(Attention.class).getFirst();
    }

    // T3: la memoria de 24 h y el validador de respuestas.

    private static final Business NORA_CON_PRECIOS = new Business(
            new BusinessId("estudio-nora"), "Estudio Nora", PHONE_NUMBER_ID,
            "Eres el asistente de Estudio Nora. Facial: 30 €. Reservas: https://nora.example/reservar",
            "Ahora mismo no puedo contestarte, te escribimos en un rato.");

    @Test
    void laIaRecibeLasNormasFijasDetrasDeLaFicha() {
        service(limits(30, "30")).attend(text("¿Cuánto cuesta un facial?"));

        assertThat(claude.lastRequest().instructions()).startsWith(BUSINESS.instructions()).contains("[NO_SE]");
        assertThat(claude.lastRequest().customerMessage()).isEqualTo("¿Cuánto cuesta un facial?");
    }

    @Test
    void recuerdaLaConversacionDeLasUltimas24Horas() {
        AttendMessageService service = service(limits(30, "30"));

        service.attend(text("¿Cuánto cuesta un facial?"));
        clock.advance(Duration.ofMinutes(5));
        service.attend(text("¿Y con masaje?"));

        assertThat(claude.lastRequest().customerMessage())
                .contains("Cliente: ¿Cuánto cuesta un facial?")
                .contains("Asistente: respuesta de claude-vertex")
                .endsWith("Mensaje nuevo del cliente:\n¿Y con masaje?");

        clock.advance(Duration.ofHours(24));
        service.attend(text("Hola otra vez"));
        assertThat(claude.lastRequest().customerMessage()).as("a las 24 h ya no recuerda nada").isEqualTo("Hola otra vez");
    }

    @Test
    void conLaMemoriaApagadaNoGuardaNada() {
        conversationSettings = ConversationSettings.OFF;
        AttendMessageService service = service(limits(30, "30"));

        service.attend(text("Hola"));
        service.attend(text("¿Y con masaje?"));

        assertThat(claude.lastRequest().customerMessage()).isEqualTo("¿Y con masaje?");
        assertThat(conversations.recent(BUSINESS.id(), pseudonymizer.pseudonymOf(BUSINESS.id(), CONTACT), Instant.EPOCH)).isEmpty();
    }

    @Test
    void siLaMemoriaFallaContestaSinElla() {
        conversationRepository = new ConversationRepository() {
            @Override
            public List<com.pablocoviza.assistant.domain.model.ConversationTurn> recent(BusinessId business,
                    com.pablocoviza.assistant.domain.model.ContactPseudonym contact, Instant since) {
                throw new IllegalStateException("Firestore caído");
            }

            @Override
            public void append(BusinessId business, com.pablocoviza.assistant.domain.model.ContactPseudonym contact,
                    List<com.pablocoviza.assistant.domain.model.ConversationTurn> turns, int keepLast, Instant forgetBefore,
                    Instant expireAt) {
                throw new IllegalStateException("Firestore caído");
            }
        };

        AttentionResult result = service(limits(30, "30")).attend(text("Hola"));

        assertThat(result).isInstanceOf(AttentionResult.Replied.class);
        assertThat(sent).containsExactly("respuesta de claude-vertex");
    }

    @Test
    void siLaIaNoLoSabeMandaLaRespuestaPrudenteAvisaYSeCalla() {
        claude.replyingWith("[NO_SE]");
        AttendMessageService service = service(limits(30, "30"));

        AttentionResult result = service.attend(text("¿Hacéis tatuajes?"));

        assertThat(result).isEqualTo(new AttentionResult.Delegated("la IA no lo sabe"));
        assertThat(sent).containsExactly(ReplySettings.DEFAULT_UNKNOWN_REPLY.replace("{negocio}", "Estudio Nora"));
        assertThat(businessNotices).singleElement().asString().contains("No se lo ha inventado")
                .as("una pregunta no es un enlace suelto").doesNotContain("enlace");
        assertThat(telemetry.of(Attention.class)).singleElement().satisfies(attention -> {
            assertThat(attention.outcome()).isEqualTo(Outcome.TRASPASO);
            assertThat(attention.reason()).isEqualTo(Reason.NO_SABE);
            assertThat(attention.guardBlocks()).isZero();
            assertThat(attention.aiAttempts()).isEqualTo(1);
        });
        assertThat(telemetry.of(WhatsAppSend.class)).singleElement().extracting(WhatsAppSend::reason).isEqualTo(SendReason.FIJA_NO_SABE);
        // La IA se ha gastado igual.
        assertThat(usage.businessUsage(BUSINESS.id(), MONTH).aiCost()).isEqualByComparingTo("0.000585");
        // Y se calla con ese cliente, sin repetir el aviso.
        clock.advance(Duration.ofMinutes(10));
        assertThat(service.attend(text("¿Hola?"))).isInstanceOf(AttentionResult.Silenced.class);
        assertThat(businessNotices).hasSize(1);
    }

    @Test
    void unImporteQueNoEstaEnLaFichaSeRegeneraUnaVez() {
        business = NORA_CON_PRECIOS;
        claude.thenReply("El facial cuesta 45 €.").thenReply("El facial cuesta 30 €.");

        AttentionResult result = service(limits(30, "30")).attend(text("¿Cuánto cuesta el facial?"));

        assertThat(result).isEqualTo(new AttentionResult.Replied("claude-vertex"));
        assertThat(sent).containsExactly("El facial cuesta 30 €.");
        assertThat(claude.calls()).isEqualTo(2);
        assertThat(claude.lastRequest().customerMessage()).contains("daba un importe que no está en la ficha");
        assertThat(telemetry.of(Attention.class)).singleElement().satisfies(attention -> {
            assertThat(attention.reason()).isEqualTo(Reason.IA);
            assertThat(attention.guardBlocks()).isEqualTo(1);
            assertThat(attention.guardRule()).isEqualTo(com.pablocoviza.assistant.application.telemetry.TelemetryEvent.GuardRule.IMPORTE);
            assertThat(attention.aiAttempts()).isEqualTo(2);
        });
        assertThat(usage.businessUsage(BUSINESS.id(), MONTH).aiCost()).as("las dos llamadas cuentan").isEqualByComparingTo("0.00117");
        assertThat(businessNotices).isEmpty();
    }

    @Test
    void siElValidadorParaDosVecesMandaLaRespuestaPrudenteYAvisa() {
        business = NORA_CON_PRECIOS;
        claude.thenReply("Llámanos al 600 11 22 33.").thenReply("Mi móvil es 600112233, escríbeme.");
        AttendMessageService service = service(limits(30, "30"));

        AttentionResult result = service.attend(text("¿Me das un teléfono?"));

        assertThat(result).isEqualTo(new AttentionResult.Delegated("el validador ha parado la respuesta"));
        assertThat(sent).containsExactly(ReplySettings.DEFAULT_UNKNOWN_REPLY.replace("{negocio}", "Estudio Nora"));
        assertThat(telemetry.of(Attention.class)).singleElement().satisfies(attention -> {
            assertThat(attention.outcome()).isEqualTo(Outcome.TRASPASO);
            assertThat(attention.reason()).isEqualTo(Reason.VALIDADOR);
            assertThat(attention.guardBlocks()).isEqualTo(2);
            assertThat(attention.guardRule()).isEqualTo(com.pablocoviza.assistant.application.telemetry.TelemetryEvent.GuardRule.TELEFONO);
        });
        assertThat(telemetry.of(WhatsAppSend.class)).singleElement().extracting(WhatsAppSend::reason).isEqualTo(SendReason.FIJA_VALIDADOR);
        assertThat(businessNotices).hasSize(1);
        clock.advance(Duration.ofMinutes(10));
        assertThat(service.attend(text("¿Hola?"))).isInstanceOf(AttentionResult.Silenced.class);
    }

    @Test
    void unEnlaceDeLaFichaPasaYUnoAjenoSeRegenera() {
        business = NORA_CON_PRECIOS;
        claude.thenReply("Reserva en https://otro.example/x").thenReply("Reserva en https://nora.example/reservar?s=facial.");

        service(limits(30, "30")).attend(text("¿Dónde reservo?"));

        assertThat(sent).containsExactly("Reserva en https://nora.example/reservar?s=facial.");
        assertThat(telemetry.of(Attention.class)).singleElement().extracting(Attention::guardBlocks).isEqualTo(1);
    }

    /** Si la IA ya dice que no lo sabe, no se valida lo demás: no se regenera para nada. */
    @Test
    void noSeDiceQueNoLoSabeNoPasaPorElValidador() {
        business = NORA_CON_PRECIOS;
        claude.replyingWith("[NO_SE] Serán unos 45 €.");

        AttentionResult result = service(limits(30, "30")).attend(text("¿Y un bono?"));

        assertThat(result).isEqualTo(new AttentionResult.Delegated("la IA no lo sabe"));
        assertThat(claude.calls()).isEqualTo(1);
    }

    private AttendMessageService service(QuotaLimits limits) {
        return service(limits, new ReplySettings(400, 150, "Ahora mismo solo leo mensajes escritos. ¿Me lo escribes?",
                Duration.ofMinutes(1430)));
    }

    private AttendMessageService service(QuotaLimits limits, ReplySettings replySettings) {
        return serviceWith(claude, limits, replySettings, processed);
    }

    private AttendMessageService serviceWith(FakeAiProvider first, QuotaLimits limits) {
        return serviceWith(first, limits, processed);
    }

    private AttendMessageService serviceWith(FakeAiProvider first, QuotaLimits limits, InMemoryProcessedMessageRepository processed) {
        return serviceWith(first, limits, new ReplySettings(400, 150, "Ahora mismo solo leo mensajes escritos. ¿Me lo escribes?",
                Duration.ofMinutes(1430)), processed);
    }

    private AttendMessageService serviceWith(FakeAiProvider first, QuotaLimits limits, ReplySettings replySettings,
            InMemoryProcessedMessageRepository processed) {
        Pricing pricing = new Pricing(Map.of(
                "claude-vertex", price("0.10", "0.50"),
                "gemini-vertex", price("0.10", "0.40")),
                // 5.000 × 0,10 $ + 300 × 0,50 $ = 650 µ$, a 0,90 €/$: 0,000585 € por respuesta.
                new BigDecimal("0.90"), Map.of("ES", new MetaRates(MetaRates.Currency.EUR, new BigDecimal("0.0166"), new BigDecimal("0.0166"), new BigDecimal("0.0585"))), 1000);
        return new AttendMessageService(
                processed,
                pseudonymizer,
                new ConfiguredBusinessRepository(List.of(business)),
                pauses,
                new QuotaPolicy(usage, limits, new CostCalculator(pricing), demoSettings),
                new AiProviderChain(List.of(first, gemini), new ChainSettings(1, 3, Duration.ofMinutes(5)), clock, telemetry),
                sender,
                usage,
                new CostCalculator(pricing),
                businessNotifier,
                notice -> {
                    operatorNotices.add(notice.text());
                    operatorSubjects.add(notice.subject());
                },
                limits,
                replySettings,
                clock,
                telemetry,
                booking,
                conversationRepository,
                conversationSettings, activity, controls, demos, voice);
    }

    /** El negocio ha excluido a ese contacto desde su panel: ni respuesta, ni aviso, ni IA (docs/panel-negocio.md, 5). */
    @Test
    void unContactoExcluidoPorElNegocioSeSilenciaSinAvisar() {
        controls.excluded().exclude(BUSINESS.id(), new com.pablocoviza.assistant.domain.model.ExcludedContact(
                pseudonymizer.pseudonymOf(BUSINESS.id(), CONTACT), "001", clock.instant()));

        AttentionResult result = service(limits(30, "30")).attend(text("PERSONA"));

        assertThat(result).isEqualTo(new AttentionResult.Silenced("contacto excluido por el negocio"));
        assertThat(sent).isEmpty();
        assertThat(businessNotices).isEmpty();
        assertThat(claude.calls()).isZero();
        assertThat(telemetry.of(Attention.class)).singleElement().satisfies(attention -> {
            assertThat(attention.outcome()).isEqualTo(Outcome.SILENCIADO);
            assertThat(attention.reason()).isEqualTo(Reason.EXCLUIDO);
        });
        assertThat(telemetry.of(BusinessPause.class)).isEmpty();
    }

    /** El negocio tiene callado al asistente desde su panel: no contesta a nadie hasta esa hora, y luego sí. */
    @Test
    void conElAsistenteCalladoPorElNegocioNoContestaANadie() {
        controls.pauses().pause(BUSINESS.id(), clock.instant().plus(Duration.ofDays(3)));
        AttendMessageService service = service(limits(30, "30"));

        assertThat(service.attend(text("Hola"))).isEqualTo(new AttentionResult.Silenced("el negocio tiene callado al asistente"));
        assertThat(sent).isEmpty();
        assertThat(claude.calls()).isZero();
        assertThat(telemetry.of(Attention.class)).singleElement().extracting(Attention::reason).isEqualTo(Reason.CALLADO);

        clock.advance(Duration.ofDays(3).plusSeconds(1));
        assertThat(service.attend(text("¿Hola?"))).isInstanceOf(AttentionResult.Replied.class);
        assertThat(sent).hasSize(1);
    }

    /**
     * Meta ha avisado de que el número del negocio se ha desconectado de la plataforma (account_update): no se contesta
     * a nadie, ni se avisa, ni se gasta IA ni el aviso de IA, y al reconectarse vuelve a contestar con ese aviso.
     */
    @Test
    void conElNumeroDesconectadoDeLaPlataformaNoContestaANadieNiGastaElAvisoDeIa() {
        controls.disconnections().record(BUSINESS.id(), new AccountDisconnection(AccountKind.PARTNER_REMOVED,
                DisconnectReason.ACCOUNT_DISCONNECTED, Initiator.USER, clock.instant()));
        AttendMessageService service = service(limits(30, "30"), replySettings("Soy el asistente de {negocio}.", null));

        AttentionResult first = service.attend(text("Hola"));
        service.attend(text("PERSONA"));
        service.attend(new IncomingMessage("wamid.audio", PHONE_NUMBER_ID, CONTACT, MessageType.AUDIO, null, clock.instant()));

        assertThat(first).isEqualTo(new AttentionResult.Silenced("número desconectado de la plataforma"));
        assertThat(sent).isEmpty();
        assertThat(claude.calls()).isZero();
        assertThat(businessNotices).isEmpty();
        assertThat(operatorNotices).isEmpty();
        assertThat(telemetry.of(WhatsAppSend.class)).isEmpty();
        assertThat(telemetry.of(BusinessPause.class)).isEmpty();
        // I12: un atencion por cada mensaje_recibido, todos silenciados por el número desconectado.
        assertThat(telemetry.of(MessageReceived.class)).hasSize(3);
        assertThat(telemetry.of(Attention.class)).hasSize(3).allSatisfy(attention -> {
            assertThat(attention.outcome()).isEqualTo(Outcome.SILENCIADO);
            assertThat(attention.reason()).isEqualTo(Reason.NUMERO_DESCONECTADO);
            assertThat(attention.aiNotice()).isFalse();
            assertThat(attention.business()).isEqualTo(BUSINESS.id());
        });

        controls.disconnections().clear(BUSINESS.id());
        assertThat(service.attend(text("¿Hola?"))).isInstanceOf(AttentionResult.Replied.class);
        assertThat(sent).singleElement().asString().startsWith("Soy el asistente de Estudio Nora.");
    }

    @Test
    void laDesconexionDeUnNegocioNoCallaAOtro() {
        controls.disconnections().record(new BusinessId("otro-negocio"), new AccountDisconnection(
                AccountKind.ACCOUNT_OFFBOARDED, null, null, clock.instant()));

        assertThat(service(limits(30, "30")).attend(text("Hola"))).isInstanceOf(AttentionResult.Replied.class);
    }

    /** Si no se puede leer si el número está desconectado, se atiende: es un refuerzo, no un punto de fallo. */
    @Test
    void siFallaLaLecturaDeLaDesconexionSeAtiendeIgual() {
        controls = new BusinessControls(controls.excluded(), controls.pauses(), controls.questions(), controls.learned(),
                new com.pablocoviza.assistant.driven.memory.InMemoryAccountDisconnectionRepository() {
                    @Override
                    public Optional<AccountDisconnection> find(BusinessId business) {
                        throw new IllegalStateException("Firestore caído");
                    }
                });

        assertThat(service(limits(30, "30")).attend(text("Hola"))).isInstanceOf(AttentionResult.Replied.class);
        assertThat(sent).containsExactly("respuesta de claude-vertex");
    }

    /** Si no se puede saber lo que decidió el negocio, se atiende: el panel es un refuerzo, no un punto de fallo. */
    @Test
    void siFallanLosControlesDelPanelSeAtiendeIgual() {
        controls = new BusinessControls(new com.pablocoviza.assistant.driven.memory.InMemoryExcludedContactRepository() {
            @Override
            public boolean isExcluded(BusinessId business, com.pablocoviza.assistant.domain.model.ContactPseudonym contact) {
                throw new IllegalStateException("Firestore caído");
            }
        }, new com.pablocoviza.assistant.driven.memory.InMemoryBusinessPauseRepository() {
            @Override
            public Optional<Instant> pausedUntil(BusinessId business) {
                throw new IllegalStateException("Firestore caído");
            }
        }, controls.questions(), controls.learned(), controls.disconnections());

        assertThat(service(limits(30, "30")).attend(text("Hola"))).isInstanceOf(AttentionResult.Replied.class);
        assertThat(sent).containsExactly("respuesta de claude-vertex");
    }

    /** La consulta («lo consulto») queda apuntada para el panel, con el teléfono para contestar desde allí. */
    @Test
    void laConsultaQuedaPendienteParaElPanel() {
        claude.replyingWith("[NO_SE]");

        service(limits(30, "30")).attend(text("¿Hacéis tatuajes?"));

        assertThat(controls.questions().pending(BUSINESS.id())).singleElement().satisfies(question -> {
            assertThat(question.contact()).isEqualTo(pseudonymizer.pseudonymOf(BUSINESS.id(), CONTACT));
            assertThat(question.phone()).isEqualTo(CONTACT);
            assertThat(question.hint()).isEqualTo("001");
            assertThat(question.askedAt()).isEqualTo(clock.instant());
            assertThat(question.status()).isEqualTo(com.pablocoviza.assistant.domain.model.PendingQuestion.Status.PENDIENTE);
        });
        assertThat(controls.questions().pending(new BusinessId("otro"))).isEmpty();
    }

    /** Lo que el negocio contestó desde el panel entra en el prompt, y sus importes pasan el validador. */
    @Test
    void lasRespuestasAprendidasVanEnElPromptYSusImportesPasanElValidador() {
        business = NORA_CON_PRECIOS;
        controls.learned().add(BUSINESS.id(), new com.pablocoviza.assistant.domain.model.LearnedAnswer("a1", "¿Tenéis parking?",
                "Sí, uno público al lado: 2 € la hora.", clock.instant()));
        claude.replyingWith("Sí, hay un parking al lado a 2 € la hora.");

        AttentionResult result = service(limits(30, "30")).attend(text("¿Dónde aparco?"));

        assertThat(result).isEqualTo(new AttentionResult.Replied("claude-vertex"));
        assertThat(sent).containsExactly("Sí, hay un parking al lado a 2 € la hora.");
        assertThat(claude.calls()).as("el validador no la para: 2 € está en lo aprendido").isEqualTo(1);
        assertThat(claude.lastRequest().instructions())
                .startsWith(NORA_CON_PRECIOS.instructions())
                .contains("Lo que el negocio ha contestado a otros clientes", "- Pregunta: ¿Tenéis parking?",
                        "  Respuesta: Sí, uno público al lado: 2 € la hora.")
                .endsWith(ConversationPrompt.RULES);
        assertThat(telemetry.of(Attention.class)).singleElement().extracting(Attention::guardBlocks).isEqualTo(0);
    }

    /** La agenda no responde: respuesta fija al cliente, aviso al negocio y a Pablo, y el mensaje queda atendido. */
    @Test
    void siLaAgendaFallaContestaLaRespuestaFijaYAvisa() {
        business = new Business(BUSINESS.id(), "Estudio Nora", PHONE_NUMBER_ID, BUSINESS.instructions(),
                BUSINESS.fallbackReply(), null, null, AgendaFixtures.barberiaCentro());
        InMemoryAgenda broken = new InMemoryAgenda() {
            @Override
            public synchronized List<com.pablocoviza.assistant.domain.agenda.Appointment> upcoming(BusinessId b,
                    com.pablocoviza.assistant.domain.agenda.AgendaCustomer customer, Instant from) {
                throw new IllegalStateException("Firestore caído");
            }
        };
        booking = new BookingService(broken, new InMemoryProposalRepository(), usage,
                (b, notice) -> businessNotices.add(notice.ownerText()), new InMemoryConsentRepository(), telemetry, clock, ZoneId.of("Europe/Madrid"));
        AttendMessageService service = service(limits(30, "30"));

        AttentionResult result = service.attend(text("quiero cita"));

        assertThat(result).isEqualTo(new AttentionResult.CannedReplied("la agenda no responde"));
        assertThat(sent).containsExactly(ReplySettings.DEFAULT_AGENDA_DOWN_REPLY.replace("{negocio}", "Estudio Nora"));
        assertThat(businessNotices).singleElement().asString().contains("no ha podido mirar la agenda");
        assertThat(operatorNotices).singleElement().asString().contains("no responde").doesNotContain("quiero cita");
        assertThat(operatorSubjects).containsExactly("La agenda de Estudio Nora no responde");
        assertThat(telemetry.of(Attention.class)).singleElement().satisfies(attention -> {
            assertThat(attention.outcome()).isEqualTo(Outcome.FIJA);
            assertThat(attention.reason()).isEqualTo(Reason.AGENDA_CAIDA);
        });
        assertThat(telemetry.of(WhatsAppSend.class)).singleElement().extracting(WhatsAppSend::reason).isEqualTo(SendReason.FIJA_AGENDA_CAIDA);
        assertThat(claude.calls()).isZero();
        // Otro mensaje en la misma hora no repite los avisos.
        service.attend(text("cita"));
        assertThat(businessNotices).hasSize(1);
        assertThat(operatorNotices).hasSize(1);
    }

    // La demo por contacto (docs/demo-por-contacto.md): en el negocio base, «DEMO-<id>» vincula al contacto con un perfil.

    private static final String DEMO_ID = "peluqueria-lola";
    private static final BusinessId DEMO_BUSINESS = new BusinessId("demo-peluqueria-lola");
    private static final String DEMO_INSTRUCTIONS = "Eres el asistente de Peluquería Lola.";
    /** La respuesta fija de los perfiles de demo de estos tests: la del tope de presupuesto. */
    private static final String DEMO_FALLBACK = "Ahora mismo no puedo contestarte, esto es una demo.";
    /** El saludo de una demo sin agenda y el de una con agenda (de pruebas): solo este invita a pedir una cita. */
    private static final String GREETING = "Esto es una demo de tu asistente: pregúntame lo que te preguntan tus clientes.";
    private static final String GREETING_WITH_AGENDA = "Esto es una demo de tu asistente: pregúntame lo que te preguntan tus clientes o pide una cita.";
    private static final String AI_NOTICE = "Hola, soy el asistente virtual con IA de {negocio}. Si prefieres que te conteste una persona, escribe PERSONA.";
    /** Los perfiles de estos tests no llevan agenda, salvo que un test ponga una antes de encender la demo. */
    private AgendaSettings demoAgenda;

    /** El perfil «peluqueria-lola»: su ficha en YAML es, en estos tests, solo el prompt; lo que contenga INVALID no valida. */
    private void demoOn(BusinessId base) {
        DemoProfiles profiles = new DemoProfiles(demoProfiles, profile -> {
            if (profile.yaml().contains("INVALID")) {
                throw new IllegalArgumentException("ficha rota");
            }
            return new Business(profile.businessId(), profile.id().equals(DEMO_ID) ? "Peluquería Lola" : "Barbería Sur",
                    PHONE_NUMBER_ID, profile.yaml(), DEMO_FALLBACK, null, null, demoAgenda);
        }, DemoSettings.DEFAULT_PROFILE_TTL, clock);
        demoSettings = new DemoSettings(base, Duration.ofDays(7), GREETING, GREETING_WITH_AGENDA);
        demos = new DemoResolver(demoSettings, profiles, demoLinks);
        demoProfiles.save(new DemoProfile(DEMO_ID, 1, DEMO_INSTRUCTIONS, clock.instant()));
    }

    private ContactPseudonym pseudonymIn(BusinessId business) {
        return pseudonymizer.pseudonymOf(business, CONTACT);
    }

    @Test
    void elCodigoDeUnaDemoVinculaAlContactoYContestaElAvisoDeIaYElSaludoSinGastarIa() {
        demoOn(BUSINESS.id());

        AttentionResult result = service(limits(30, "30"), replySettings(AI_NOTICE, null)).attend(text("DEMO-peluqueria-lola"));

        assertThat(result).isEqualTo(new AttentionResult.CannedReplied("saludo de la demo"));
        assertThat(sent).containsExactly("Hola, soy el asistente virtual con IA de Peluquería Lola. Si prefieres que te conteste"
                + " una persona, escribe PERSONA.\n\n" + GREETING);
        assertThat(claude.calls()).isZero();
        // El vínculo, con el seudónimo del contacto en el negocio base, vale los 7 días.
        assertThat(demoLinks.demoOf(BUSINESS.id(), pseudonymIn(BUSINESS.id()), clock.instant())).contains(DEMO_ID);
        assertThat(demoLinks.demoOf(BUSINESS.id(), pseudonymIn(BUSINESS.id()), clock.instant().plus(Duration.ofDays(7)))).isEmpty();
        // El aviso de IA queda dado en la demo, no en la base; y el uso cuenta en el negocio virtual.
        assertThat(usage.isMarked("ai-notice:demo-peluqueria-lola:" + pseudonymIn(DEMO_BUSINESS).value())).isTrue();
        assertThat(usage.isMarked("ai-notice:estudio-nora:" + pseudonymIn(BUSINESS.id()).value())).isFalse();
        assertThat(usage.businessUsage(DEMO_BUSINESS, MONTH).replies()).isEqualTo(1);
        assertThat(usage.businessUsage(DEMO_BUSINESS, MONTH).aiCost()).isEqualByComparingTo("0");
        assertThat(usage.demosUsage(BUSINESS.id(), MONTH).replies()).as("y en el total de las demos del número").isEqualTo(1);
        assertThat(usage.businessUsage(BUSINESS.id(), MONTH).replies()).isZero();
        // Los tres eventos, con el negocio virtual y el seudónimo con su clave derivada.
        assertThat(telemetry.events()).extracting(e -> e.getClass().getSimpleName())
                .containsExactly("MessageReceived", "WhatsAppSend", "Attention");
        Attention attention = onlyAttention();
        assertThat(attention.outcome()).isEqualTo(Outcome.FIJA);
        assertThat(attention.reason()).isEqualTo(Reason.DEMO_SALUDO);
        assertThat(attention.business()).isEqualTo(DEMO_BUSINESS);
        assertThat(attention.contact()).isEqualTo(pseudonymIn(DEMO_BUSINESS)).isNotEqualTo(pseudonymIn(BUSINESS.id()));
        assertThat(attention.aiNotice()).isTrue();
        assertThat(attention.aiAttempts()).isZero();
        assertThat(telemetry.of(MessageReceived.class)).singleElement().extracting(MessageReceived::business).isEqualTo(DEMO_BUSINESS);
        // Cuadre de docs/eventos-v1.md: atencion demo_saludo <-> whatsapp_envio fija_demo.
        assertThat(telemetry.of(WhatsAppSend.class)).singleElement().satisfies(send -> {
            assertThat(send.reason()).isEqualTo(SendReason.FIJA_DEMO);
            assertThat(send.result()).isEqualTo(SendResult.ACEPTADO);
            assertThat(send.business()).isEqualTo(DEMO_BUSINESS);
        });
    }

    @Test
    void elCodigoSeReconoceSinDistinguirMayusculasNiEspacios() {
        demoOn(BUSINESS.id());
        AttendMessageService service = service(limits(30, "30"));

        service.attend(text("  demo-PELUQUERIA-lola \n"));

        assertThat(sent).containsExactly(GREETING);
        assertThat(demoLinks.demoOf(BUSINESS.id(), pseudonymIn(BUSINESS.id()), clock.instant())).contains(DEMO_ID);
    }

    /**
     * El enlace deja escrita una frase con el código al final (demo-prd.sh): se envía tal cual y abre la demo. Vale
     * aunque el negocio la retoque, mientras el código siga dentro (la tabla entera está en DemoResolverTest).
     */
    @Test
    void laFraseDelEnlaceConElCodigoDentroAbreLaDemoSinPasarPorLaIa() {
        demoOn(BUSINESS.id());
        AttendMessageService service = service(limits(30, "30"));

        AttentionResult result = service.attend(text("Hola, quiero ver mi demo: DEMO-peluqueria-lola"));

        assertThat(result).isEqualTo(new AttentionResult.CannedReplied("saludo de la demo"));
        assertThat(sent).containsExactly(GREETING);
        assertThat(claude.calls()).isZero();
        assertThat(demoLinks.demoOf(BUSINESS.id(), pseudonymIn(BUSINESS.id()), clock.instant())).contains(DEMO_ID);
    }

    /**
     * Solo una demo con agenda (de pruebas) invita a pedir una cita en el saludo: una autoescuela no la reserva, y el
     * 6/11/2026 su saludo lo prometía. Los demás tests, sin agenda, reciben el saludo sin la cita.
     */
    @Test
    void elSaludoSoloOfreceCitaSiLaDemoTieneAgenda() {
        demoAgenda = AgendaFixtures.barberiaCentro();
        demoOn(BUSINESS.id());
        AttendMessageService service = service(limits(30, "30"));

        service.attend(text("DEMO-peluqueria-lola"));

        assertThat(sent).containsExactly(GREETING_WITH_AGENDA);
        assertThat(claude.calls()).isZero();
    }

    /**
     * Al abrir una demo, Pablo recibe el aviso (una vez por contacto y día, sin teléfono): el negocio la está probando y
     * es el momento de escribirle. Volver a tocar el enlace el mismo día no repite el aviso; otro día, sí.
     */
    @Test
    void abrirUnaDemoAvisaAPabloUnaVezPorContactoYDia() {
        demoOn(BUSINESS.id());
        AttendMessageService service = service(limits(30, "30"));

        service.attend(text("DEMO-peluqueria-lola"));
        service.attend(text("Hola, quiero ver mi demo: DEMO-peluqueria-lola"));

        assertThat(operatorSubjects).containsExactly("Peluquería Lola ha abierto su demo");
        assertThat(operatorNotices).singleElement().asString()
                .startsWith("Alguien ha abierto la demo de Peluquería Lola con su enlace.")
                .doesNotContain(CONTACT.phoneNumber());
        assertThat(businessNotices).as("una demo no tiene correo del negocio").isEmpty();

        clock.advance(Duration.ofDays(1));
        service.attend(text("DEMO-peluqueria-lola"));

        assertThat(operatorSubjects).hasSize(2);
    }

    @Test
    void despuesDelCodigoElContactoSeAtiendeConLasInstruccionesDelPerfilYTodoVaPorElNegocioVirtual() {
        demoOn(BUSINESS.id());
        AttendMessageService service = service(limits(30, "30"), replySettings(AI_NOTICE, null));
        service.attend(text("DEMO-peluqueria-lola"));
        telemetry.clear();
        sent.clear();

        AttentionResult result = service.attend(text("¿Cuánto cuesta un corte?"));

        assertThat(result).isEqualTo(new AttentionResult.Replied("claude-vertex"));
        assertThat(claude.lastRequest().instructions()).startsWith(DEMO_INSTRUCTIONS).doesNotContain("Estudio Nora");
        assertThat(sent).containsExactly("respuesta de claude-vertex");
        assertThat(telemetry.events()).extracting(e -> e.getClass().getSimpleName())
                .containsExactly("MessageReceived", "AiAttempt", "WhatsAppSend", "Attention");
        assertThat(telemetry.of(MessageReceived.class)).singleElement().extracting(MessageReceived::business).isEqualTo(DEMO_BUSINESS);
        assertThat(telemetry.of(Attention.class)).singleElement().satisfies(attention -> {
            assertThat(attention.business()).isEqualTo(DEMO_BUSINESS);
            assertThat(attention.contact()).isEqualTo(pseudonymIn(DEMO_BUSINESS));
            assertThat(attention.reason()).isEqualTo(Reason.IA);
            assertThat(attention.aiNotice()).as("el aviso de IA ya se dio con el saludo").isFalse();
        });
        assertThat(telemetry.of(AiAttempt.class)).singleElement().extracting(AiAttempt::business).isEqualTo(DEMO_BUSINESS);
        assertThat(telemetry.of(WhatsAppSend.class)).singleElement().satisfies(send -> {
            assertThat(send.business()).isEqualTo(DEMO_BUSINESS);
            assertThat(send.reason()).isEqualTo(SendReason.IA);
        });
        // El uso, la actividad y la conversación son de la demo; la base no se entera.
        assertThat(usage.businessUsage(DEMO_BUSINESS, MONTH).replies()).isEqualTo(2);
        assertThat(usage.businessUsage(BUSINESS.id(), MONTH).replies()).isZero();
        assertThat(activity.lastInboundAt(DEMO_BUSINESS, pseudonymIn(DEMO_BUSINESS))).contains(clock.instant());
        assertThat(activity.lastInboundAt(BUSINESS.id(), pseudonymIn(BUSINESS.id()))).as("el código ya fue de la demo").isEmpty();
        assertThat(conversations.recent(DEMO_BUSINESS, pseudonymIn(DEMO_BUSINESS), clock.instant().minus(Duration.ofHours(24))))
                .hasSize(2);
        assertThat(conversations.recent(BUSINESS.id(), pseudonymIn(BUSINESS.id()), clock.instant().minus(Duration.ofHours(24))))
                .isEmpty();
    }

    @Test
    void otroContactoSinCodigoSigueHablandoConElNegocioBase() {
        demoOn(BUSINESS.id());
        AttendMessageService service = service(limits(30, "30"));
        service.attend(text("DEMO-peluqueria-lola"));
        claude.replyingWith("Soy la base");

        AttentionResult result = service.attend(new IncomingMessage("wamid.otro", PHONE_NUMBER_ID, new ContactId("34600000002"),
                MessageType.TEXT, "Hola", clock.instant()));

        assertThat(result).isEqualTo(new AttentionResult.Replied("claude-vertex"));
        assertThat(claude.lastRequest().instructions()).startsWith(BUSINESS.instructions());
        assertThat(telemetry.of(Attention.class)).last().extracting(Attention::business).isEqualTo(BUSINESS.id());
    }

    @Test
    void unCodigoDeUnPerfilQueNoExisteNoCambiaNadaYSeAtiendeComoLaBase() {
        demoOn(BUSINESS.id());

        AttentionResult result = service(limits(30, "30")).attend(text("DEMO-no-existe"));

        assertThat(result).isEqualTo(new AttentionResult.Replied("claude-vertex"));
        assertThat(claude.lastRequest().instructions()).startsWith(BUSINESS.instructions());
        assertThat(demoLinks.demoOf(BUSINESS.id(), pseudonymIn(BUSINESS.id()), clock.instant())).isEmpty();
        assertThat(telemetry.of(Attention.class)).singleElement().satisfies(attention -> {
            assertThat(attention.business()).isEqualTo(BUSINESS.id());
            assertThat(attention.reason()).isEqualTo(Reason.IA);
        });
    }

    /** Quien ya está en una demo y manda un código que no existe sigue donde estaba: «no cambia nada». */
    @Test
    void unCodigoDesconocidoNoSacaAlContactoDeSuDemo() {
        demoOn(BUSINESS.id());
        AttendMessageService service = service(limits(30, "30"));
        service.attend(text("DEMO-peluqueria-lola"));

        service.attend(text("DEMO-no-existe"));

        assertThat(claude.lastRequest().instructions()).startsWith(DEMO_INSTRUCTIONS);
        assertThat(demoLinks.demoOf(BUSINESS.id(), pseudonymIn(BUSINESS.id()), clock.instant())).contains(DEMO_ID);
    }

    @Test
    void otroCodigoCambiaElVinculoALaUltimaDemo() {
        demoOn(BUSINESS.id());
        demoProfiles.save(new DemoProfile("barberia-sur", 1, "Eres el asistente de Barbería Sur.", clock.instant()));
        AttendMessageService service = service(limits(30, "30"));
        service.attend(text("DEMO-peluqueria-lola"));

        service.attend(text("DEMO-barberia-sur"));
        service.attend(text("¿Qué hacéis?"));

        assertThat(claude.lastRequest().instructions()).startsWith("Eres el asistente de Barbería Sur.");
        assertThat(demoLinks.demoOf(BUSINESS.id(), pseudonymIn(BUSINESS.id()), clock.instant())).contains("barberia-sur");
    }

    @Test
    void conElVinculoCaducadoVuelveAlNegocioBase() {
        demoOn(BUSINESS.id());
        AttendMessageService service = service(limits(30, "30"));
        service.attend(text("DEMO-peluqueria-lola"));
        clock.advance(Duration.ofDays(7).minusSeconds(1));
        service.attend(text("Todavía en la demo"));
        assertThat(claude.lastRequest().instructions()).startsWith(DEMO_INSTRUCTIONS);

        clock.advance(Duration.ofSeconds(1));
        service.attend(text("Ya no"));

        assertThat(claude.lastRequest().instructions()).startsWith(BUSINESS.instructions());
        assertThat(telemetry.of(Attention.class)).last().extracting(Attention::business).isEqualTo(BUSINESS.id());
    }

    @Test
    void siSeBorraElPerfilElContactoVuelveAlNegocioBaseCuandoCaducaLaCache() {
        demoOn(BUSINESS.id());
        AttendMessageService service = service(limits(30, "30"));
        service.attend(text("DEMO-peluqueria-lola"));
        demoProfiles.delete(DEMO_ID);

        service.attend(text("Con la caché"));
        assertThat(claude.lastRequest().instructions()).as("una caché de 60 s: la demo sigue un minuto").startsWith(DEMO_INSTRUCTIONS);

        clock.advance(DemoProfiles.TTL.plusSeconds(1));
        service.attend(text("Sin perfil"));

        assertThat(claude.lastRequest().instructions()).startsWith(BUSINESS.instructions());
        assertThat(telemetry.of(Attention.class)).last().extracting(Attention::business).isEqualTo(BUSINESS.id());
    }

    @Test
    void conUnaVersionNuevaQueNoValidaSeguimosConLaUltimaBuena() {
        demoOn(BUSINESS.id());
        AttendMessageService service = service(limits(30, "30"));
        service.attend(text("DEMO-peluqueria-lola"));
        demoProfiles.save(new DemoProfile(DEMO_ID, 2, "INVALID", clock.instant()));
        clock.advance(DemoProfiles.TTL.plusSeconds(1));

        service.attend(text("¿Qué tal?"));

        assertThat(claude.lastRequest().instructions()).startsWith(DEMO_INSTRUCTIONS);
        assertThat(telemetry.of(Attention.class)).last().extracting(Attention::business).isEqualTo(DEMO_BUSINESS);
    }

    @Test
    void unNegocioQueNoEsLaDemoNoLaResuelve() {
        demoOn(new BusinessId("otro-negocio"));
        AttendMessageService service = service(limits(30, "30"));

        AttentionResult result = service.attend(text("DEMO-peluqueria-lola"));

        assertThat(result).isEqualTo(new AttentionResult.Replied("claude-vertex"));
        assertThat(claude.lastRequest().instructions()).startsWith(BUSINESS.instructions());
        assertThat(claude.lastRequest().customerMessage()).contains("DEMO-peluqueria-lola");
        assertThat(demoLinks.demoOf(BUSINESS.id(), pseudonymIn(BUSINESS.id()), clock.instant())).isEmpty();
        assertThat(telemetry.of(Attention.class)).singleElement().extracting(Attention::business).isEqualTo(BUSINESS.id());
    }

    @Test
    void conLaDemoApagadaElCodigoEsUnMensajeMas() {
        demoOn(BUSINESS.id());
        demos = new DemoResolver(new DemoSettings(null, Duration.ofDays(7), GREETING),
                new DemoProfiles(demoProfiles, profile -> {
                    throw new AssertionError("no debería analizar nada");
                }, DemoSettings.DEFAULT_PROFILE_TTL, clock), demoLinks);

        assertThat(service(limits(30, "30")).attend(text("DEMO-peluqueria-lola"))).isInstanceOf(AttentionResult.Replied.class);
        assertThat(claude.lastRequest().instructions()).startsWith(BUSINESS.instructions());
    }

    /** Los límites van por negocio virtual: la cuota de un contacto en su demo no gasta la de otra ni la de la base. */
    @Test
    void lasCuotasVanPorElNegocioVirtual() {
        demoOn(BUSINESS.id());
        AttendMessageService service = service(limits(2, "30"));

        service.attend(text("DEMO-peluqueria-lola"));
        service.attend(text("Uno"));
        AttentionResult third = service.attend(text("Dos"));

        assertThat(third).isEqualTo(new AttentionResult.Silenced("límite diario del contacto"));
        assertThat(telemetry.of(QuotaCrossed.class)).singleElement().extracting(QuotaCrossed::business).isEqualTo(DEMO_BUSINESS);
        assertThat(usage.incrementContactMessages(BUSINESS.id(), pseudonymIn(BUSINESS.id()), LocalDate.now(clock)))
                .as("en la base no ha gastado nada").isEqualTo(1);
    }

    @Test
    void laPausaYElAvisoDelNegocioVirtualFuncionanComoEnCualquierNegocio() {
        demoOn(BUSINESS.id());
        AttendMessageService service = service(limits(30, "30"));
        service.attend(text("DEMO-peluqueria-lola"));
        pauses.extendPause(DEMO_BUSINESS, pseudonymIn(DEMO_BUSINESS), clock.instant().plusSeconds(3600));
        sent.clear();

        AttentionResult result = service.attend(text("Hola"));

        assertThat(result).isEqualTo(new AttentionResult.Silenced("el negocio contesta a mano"));
        assertThat(sent).isEmpty();
        assertThat(telemetry.of(BusinessPause.class)).singleElement().extracting(BusinessPause::business).isEqualTo(DEMO_BUSINESS);
    }

    /**
     * En una demo no hay negocio detrás: quien escribe PERSONA es el negocio interesado probándola (Pablo, el 1/11/2026,
     * se quedó sin respuesta 12 h y sin correo). Sale el texto de la demo, que cuenta qué haría el asistente de verdad,
     * sin pausa ni aviso, y el siguiente mensaje lo vuelve a contestar la IA. El evento: fija, con el motivo de siempre.
     */
    @Test
    void enUnaDemoPedirUnaPersonaNoCallaAlAsistenteNiAvisaANadieYExplicaQueHariaDeVerdad() {
        demoOn(BUSINESS.id());
        AttendMessageService service = service(limits(30, "30"), replySettings(AI_NOTICE, null));
        service.attend(text("DEMO-peluqueria-lola"));
        sent.clear();
        telemetry.clear();

        AttentionResult result = service.attend(text("PERSONA"));

        assertThat(result).isEqualTo(new AttentionResult.CannedReplied("demo: el cliente pide una persona"));
        assertThat(sent).containsExactly(DemoSettings.DEFAULT_HANDOFF_REPLY);
        assertThat(sent.getFirst()).as("el aviso de IA ya se dio con el saludo").doesNotContain("asistente virtual");
        assertThat(claude.calls()).isZero();
        assertThat(businessNotices).isEmpty();
        assertThat(pauses.pausedUntil(DEMO_BUSINESS, pseudonymIn(DEMO_BUSINESS))).isEmpty();
        assertThat(pauses.pausedUntil(BUSINESS.id(), pseudonymIn(BUSINESS.id()))).isEmpty();
        Attention attention = onlyAttention();
        assertThat(attention.outcome()).isEqualTo(Outcome.FIJA);
        assertThat(attention.reason()).isEqualTo(Reason.PERSONA);
        assertThat(attention.business()).isEqualTo(DEMO_BUSINESS);
        assertThat(attention.contact()).isEqualTo(pseudonymIn(DEMO_BUSINESS));
        assertThat(telemetry.of(WhatsAppSend.class)).singleElement().satisfies(send -> {
            assertThat(send.reason()).isEqualTo(SendReason.FIJA_PERSONA);
            assertThat(send.business()).isEqualTo(DEMO_BUSINESS);
        });

        // Sigue atendido: lo siguiente lo contesta la IA con la ficha de la demo.
        AttentionResult next = service.attend(text("¿Y cuánto cuesta un corte?"));
        assertThat(next).isEqualTo(new AttentionResult.Replied("claude-vertex"));
        assertThat(claude.lastRequest().instructions()).startsWith(DEMO_INSTRUCTIONS);
        assertThat(sent).hasSize(2);
    }

    @Test
    void enUnaDemoUnaQuejaRecibeSuTextoYSigueAtendida() {
        demoOn(BUSINESS.id());
        AttendMessageService service = service(limits(30, "30"));
        service.attend(text("DEMO-peluqueria-lola"));
        sent.clear();
        telemetry.clear();

        AttentionResult result = service.attend(text("Me dejasteis plantada una hora"));

        assertThat(result).isEqualTo(new AttentionResult.CannedReplied("demo: una queja"));
        assertThat(sent).containsExactly(DemoSettings.DEFAULT_HANDOFF_REPLY_COMPLAINT);
        assertThat(businessNotices).isEmpty();
        assertThat(pauses.pausedUntil(DEMO_BUSINESS, pseudonymIn(DEMO_BUSINESS))).isEmpty();
        Attention attention = onlyAttention();
        assertThat(attention.outcome()).isEqualTo(Outcome.FIJA);
        assertThat(attention.reason()).isEqualTo(Reason.QUEJA);
        assertThat(telemetry.of(WhatsAppSend.class)).singleElement().extracting(WhatsAppSend::reason).isEqualTo(SendReason.FIJA_TRASPASO);
    }

    /**
     * Una avalancha de números que piden una persona: el negocio recibe cinco avisos, uno de «te están escribiendo
     * muchos clientes a la vez» y el resto de la hora, ninguno; a la hora siguiente, otra vez.
     */
    @Test
    void losAvisosPorContactoVanComoMuchoDeCincoContactosPorNegocioYHora() {
        AttendMessageService service = service(limits(30, "30"));

        for (int i = 1; i <= 8; i++) {
            service.attend(new IncomingMessage("wamid.persona" + i, PHONE_NUMBER_ID, new ContactId("3461100000" + i),
                    MessageType.TEXT, "Pásame con el dueño", clock.instant()));
        }

        assertThat(businessNotices).hasSize(6);
        assertThat(businessNotices.subList(0, 5)).allSatisfy(notice -> assertThat(notice).contains("ha pedido que le conteste una persona"));
        assertThat(businessNotices.get(5)).contains("5 clientes distintos", "no te mando un correo por cada uno");
        assertThat(sent).as("a cada cliente se le contesta igual, con tope o sin él").hasSize(8);

        clock.advance(Duration.ofHours(1));
        service.attend(new IncomingMessage("wamid.persona9", PHONE_NUMBER_ID, new ContactId("34611000009"), MessageType.TEXT,
                "Pásame con el dueño", clock.instant()));
        assertThat(businessNotices).hasSize(7);
        assertThat(businessNotices.getLast()).contains("ha pedido que le conteste una persona");
    }

    /** En salud, como siempre (I10): el evento no lleva el seudónimo, y la demo tampoco se calla. */
    @Test
    void enUnaDemoUnTemaDeSaludRecibeSuTextoSinSeudonimoEnElEventoYSigueAtendida() {
        demoOn(BUSINESS.id());
        AttendMessageService service = service(limits(30, "30"));
        service.attend(text("DEMO-peluqueria-lola"));
        sent.clear();
        telemetry.clear();

        AttentionResult result = service.attend(text("Estoy embarazada, ¿puedo hacerme la keratina?"));

        assertThat(result).isEqualTo(new AttentionResult.CannedReplied("demo: un tema de salud"));
        assertThat(sent).containsExactly(DemoSettings.DEFAULT_HANDOFF_REPLY_HEALTH);
        assertThat(claude.calls()).isZero();
        assertThat(businessNotices).isEmpty();
        assertThat(pauses.pausedUntil(DEMO_BUSINESS, pseudonymIn(DEMO_BUSINESS))).isEmpty();
        Attention attention = onlyAttention();
        assertThat(attention.outcome()).isEqualTo(Outcome.FIJA);
        assertThat(attention.reason()).isEqualTo(Reason.SALUD);
        assertThat(attention.contact()).isNull();
        assertThat(attention.business()).isEqualTo(DEMO_BUSINESS);
        assertThat(telemetry.of(MessageReceived.class)).singleElement().extracting(MessageReceived::contact).isNull();
        assertThat(telemetry.of(WhatsAppSend.class)).singleElement().extracting(WhatsAppSend::contact).isNull();

        assertThat(service.attend(text("¿Qué horario tenéis?"))).isEqualTo(new AttentionResult.Replied("claude-vertex"));
    }

    /**
     * La IA que no lo sabe, en una demo: el texto de la demo en vez de la respuesta prudente, sin pausa, sin aviso y sin
     * consulta pendiente (no hay panel que la lea); la conversación se recuerda y el siguiente mensaje va a la IA.
     */
    @Test
    void enUnaDemoLaIaQueNoLoSabeContestaElTextoDeLaDemoYSigueAtendida() {
        demoOn(BUSINESS.id());
        AttendMessageService service = service(limits(30, "30"));
        service.attend(text("DEMO-peluqueria-lola"));
        sent.clear();
        telemetry.clear();
        claude.replyingWith("[NO_SE] Creo que la keratina son 80 €.");

        AttentionResult result = service.attend(text("¿Cuánto cuesta la keratina?"));

        assertThat(result).isEqualTo(new AttentionResult.CannedReplied("demo: la IA no lo sabe"));
        assertThat(sent).containsExactly(DemoSettings.DEFAULT_UNKNOWN_REPLY);
        assertThat(businessNotices).isEmpty();
        assertThat(pauses.pausedUntil(DEMO_BUSINESS, pseudonymIn(DEMO_BUSINESS))).isEmpty();
        assertThat(controls.questions().pending(DEMO_BUSINESS)).isEmpty();
        Attention attention = onlyAttention();
        assertThat(attention.outcome()).isEqualTo(Outcome.FIJA);
        assertThat(attention.reason()).isEqualTo(Reason.NO_SABE);
        assertThat(attention.aiAttempts()).isEqualTo(1);
        assertThat(telemetry.of(WhatsAppSend.class)).singleElement().extracting(WhatsAppSend::reason).isEqualTo(SendReason.FIJA_NO_SABE);
        assertThat(usage.businessUsage(DEMO_BUSINESS, MONTH).aiCost()).as("la IA se gastó igual").isGreaterThan(BigDecimal.ZERO);
        assertThat(conversations.recent(DEMO_BUSINESS, pseudonymIn(DEMO_BUSINESS), clock.instant().minus(Duration.ofHours(24))))
                .as("la pregunta y la respuesta quedan en la memoria de la demo").hasSize(2);

        // Sin importes: la ficha de este perfil no tiene precios y el validador pararía uno.
        claude.replyingWith("Sí, hacemos cortes de mujer y de hombre.");
        assertThat(service.attend(text("¿Hacéis cortes?"))).isEqualTo(new AttentionResult.Replied("claude-vertex"));
        assertThat(sent).hasSize(2);
    }

    @Test
    void enUnaDemoElValidadorQueParaDosVecesContestaElTextoDeLaDemoYSigueAtendida() {
        demoOn(BUSINESS.id());
        AttendMessageService service = service(limits(30, "30"));
        service.attend(text("DEMO-peluqueria-lola"));
        sent.clear();
        telemetry.clear();
        claude.thenReply("Llámanos al 600 11 22 33.").thenReply("Mi móvil es 600112233, escríbeme.");

        AttentionResult result = service.attend(text("¿Me das un teléfono?"));

        assertThat(result).isEqualTo(new AttentionResult.CannedReplied("demo: el validador ha parado la respuesta"));
        assertThat(sent).containsExactly(DemoSettings.DEFAULT_UNKNOWN_REPLY);
        assertThat(businessNotices).isEmpty();
        assertThat(pauses.pausedUntil(DEMO_BUSINESS, pseudonymIn(DEMO_BUSINESS))).isEmpty();
        Attention attention = onlyAttention();
        assertThat(attention.outcome()).isEqualTo(Outcome.FIJA);
        assertThat(attention.reason()).isEqualTo(Reason.VALIDADOR);
        assertThat(attention.guardBlocks()).isEqualTo(2);
        assertThat(telemetry.of(WhatsAppSend.class)).singleElement().extracting(WhatsAppSend::reason).isEqualTo(SendReason.FIJA_VALIDADOR);
    }

    /**
     * La demo pública (el negocio base de la demo, sin perfil): quien la prueba es un negocio interesado, así que no se
     * calla con él y recibe el texto de demo; pero el aviso y la consulta en el panel salen igual, para que Pablo, que
     * tiene ese correo, pueda probarlos (decidido por Pablo el 21/11/2026; antes se callaba 12 h).
     */
    @Test
    void enLaDemoPublicaPersonaRecibeElTextoDeDemoSinPausaPeroConAvisoYConsulta() {
        demoOn(BUSINESS.id());
        AttendMessageService service = service(limits(30, "30"));

        AttentionResult result = service.attend(text("PERSONA"));

        assertThat(result).isEqualTo(new AttentionResult.CannedReplied("demo: el cliente pide una persona"));
        assertThat(sent).singleElement().asString().endsWith(DemoSettings.DEFAULT_HANDOFF_REPLY);
        assertThat(pauses.pausedUntil(BUSINESS.id(), pseudonymIn(BUSINESS.id()))).isEmpty();
        assertThat(noticeObjects).singleElement()
                .isEqualTo(new BusinessNotice.HandoffRequested(pseudonymIn(BUSINESS.id()), HandoffReason.PERSONA));
        assertThat(controls.questions().pending(BUSINESS.id())).singleElement()
                .satisfies(question -> assertThat(question.phone()).isEqualTo(CONTACT));
        assertThat(onlyAttention().outcome()).isEqualTo(Outcome.FIJA);
        assertThat(onlyAttention().reason()).isEqualTo(Reason.PERSONA);

        // Sigue atendido: lo siguiente lo contesta la IA.
        assertThat(service.attend(text("¿Qué horario tenéis?"))).isEqualTo(new AttentionResult.Replied("claude-vertex"));
    }

    @Test
    void enLaDemoPublicaUnaConsultaRecibeElTextoDeDemoSinPausaPeroConAvisoYConsulta() {
        demoOn(BUSINESS.id());
        claude.replyingWith("[NO_SE]");
        AttendMessageService service = service(limits(30, "30"));

        AttentionResult result = service.attend(text("¿Hacéis tinte de barba?"));

        assertThat(result).isEqualTo(new AttentionResult.CannedReplied("demo: la IA no lo sabe"));
        assertThat(sent).singleElement().asString().endsWith(DemoSettings.DEFAULT_UNKNOWN_REPLY);
        assertThat(pauses.pausedUntil(BUSINESS.id(), pseudonymIn(BUSINESS.id()))).isEmpty();
        assertThat(noticeObjects).singleElement().isInstanceOf(BusinessNotice.QuestionPending.class);
        assertThat(controls.questions().pending(BUSINESS.id())).hasSize(1);
        assertThat(onlyAttention().outcome()).isEqualTo(Outcome.FIJA);
        assertThat(onlyAttention().reason()).isEqualTo(Reason.NO_SABE);
    }

    /** En salud, la demo pública tampoco se calla; el aviso va sin seudónimo y no queda nada en el panel (I10). */
    @Test
    void enLaDemoPublicaSaludRecibeElTextoDeDemoYNoQuedaNadaEnElPanel() {
        demoOn(BUSINESS.id());
        AttendMessageService service = service(limits(30, "30"));

        AttentionResult result = service.attend(text("Estoy embarazada, ¿puedo hacerme la keratina?"));

        assertThat(result).isEqualTo(new AttentionResult.CannedReplied("demo: un tema de salud"));
        assertThat(sent).singleElement().asString().endsWith(DemoSettings.DEFAULT_HANDOFF_REPLY_HEALTH);
        assertThat(pauses.pausedUntil(BUSINESS.id(), pseudonymIn(BUSINESS.id()))).isEmpty();
        assertThat(noticeObjects).singleElement().isEqualTo(new BusinessNotice.HandoffRequested(null, HandoffReason.SALUD));
        assertThat(controls.questions().pending(BUSINESS.id())).isEmpty();
        assertThat(onlyAttention().contact()).isNull();
    }

    /** Un negocio que no es la base de la demo sigue callándose y avisando como siempre. */
    @Test
    void conLaDemoEnOtroNegocioPersonaSigueSiendoUnTraspaso() {
        demoOn(new BusinessId("barberia-norte"));
        AttendMessageService service = service(limits(30, "30"));

        AttentionResult result = service.attend(text("PERSONA"));

        assertThat(result).isEqualTo(new AttentionResult.Delegated("el cliente pide una persona"));
        assertThat(businessNotices).hasSize(1);
        assertThat(pauses.pausedUntil(BUSINESS.id(), pseudonymIn(BUSINESS.id()))).isPresent();
        assertThat(onlyAttention().outcome()).isEqualTo(Outcome.TRASPASO);
    }

    // ---------------------------------------------------- lo que queda en el panel para un negocio sin app (21/11/2026)

    private static final Business NORA_CON_CORREO = new Business(BUSINESS.id(), "Estudio Nora", PHONE_NUMBER_ID,
            BUSINESS.instructions(), BUSINESS.fallbackReply(), "nora@negocio.example");

    /** La respuesta de espera promete que le escriben: el cliente queda en el panel y el aviso lo sabe. */
    @Test
    void conLaIaCaidaElClienteQuedaEnElPanel() {
        business = NORA_CON_CORREO;
        claude.failing();
        gemini.failing();

        service(limits(30, "30")).attend(text("¿Tenéis hueco el sábado?"));

        assertThat(controls.questions().pending(BUSINESS.id())).singleElement()
                .satisfies(question -> assertThat(question.phone()).isEqualTo(CONTACT));
        assertThat(noticeObjects).singleElement()
                .isEqualTo(new BusinessNotice.AiUnavailable(pseudonymIn(BUSINESS.id()), true));
        assertThat(pauses.pausedUntil(BUSINESS.id(), pseudonymIn(BUSINESS.id()))).as("no se calla").isEmpty();
    }

    /** Sin correo no hay panel (una demo por contacto): no se apunta nada y el aviso no lo promete. */
    @Test
    void conLaIaCaidaSinCorreoNoSeApuntaNada() {
        claude.failing();
        gemini.failing();

        service(limits(30, "30")).attend(text("¿Tenéis hueco el sábado?"));

        assertThat(controls.questions().pending(BUSINESS.id())).isEmpty();
        assertThat(noticeObjects).singleElement()
                .isEqualTo(new BusinessNotice.AiUnavailable(pseudonymIn(BUSINESS.id()), false));
    }

    /** Si la consulta no se puede apuntar, el aviso sale igual y no la promete. */
    @Test
    void conLaIaCaidaYElPanelCaidoElAvisoNoPrometeElPanel() {
        business = NORA_CON_CORREO;
        controls = new BusinessControls(controls.excluded(), controls.pauses(),
                new com.pablocoviza.assistant.driven.memory.InMemoryPendingQuestionRepository() {
                    @Override
                    public void create(com.pablocoviza.assistant.domain.model.PendingQuestion question) {
                        throw new IllegalStateException("Firestore caído");
                    }
                }, controls.learned(), controls.disconnections());
        claude.failing();
        gemini.failing();

        service(limits(30, "30")).attend(text("¿Tenéis hueco el sábado?"));

        assertThat(noticeObjects).singleElement()
                .isEqualTo(new BusinessNotice.AiUnavailable(pseudonymIn(BUSINESS.id()), false));
        assertThat(telemetry.of(WhatsAppSend.class)).extracting(WhatsAppSend::reason).containsExactly(SendReason.FIJA_IA_CAIDA);
    }

    /** Un fallo deja al cliente sin nada: queda en el panel para contestarle desde ahí. */
    @Test
    void siFallaLaAtencionElClienteQuedaEnElPanel() {
        business = NORA_CON_CORREO;
        sender = (business, to, text) -> {
            throw new IllegalStateException("WhatsApp caído");
        };

        assertThatThrownBy(() -> service(limits(30, "30")).attend(text("Hola"))).isInstanceOf(IllegalStateException.class);

        assertThat(controls.questions().pending(BUSINESS.id())).singleElement()
                .satisfies(question -> assertThat(question.phone()).isEqualTo(CONTACT));
        assertThat(noticeObjects).singleElement()
                .isEqualTo(new BusinessNotice.MessageUnattended(pseudonymIn(BUSINESS.id()), true));
    }

    /** Si el traspaso ya lo apuntó antes del fallo, no se apunta dos veces, y el aviso del fallo manda al panel. */
    @Test
    void siFallaElEnvioDeUnTraspasoLaConsultaNoSeApuntaDosVeces() {
        business = NORA_CON_CORREO;
        sender = (business, to, text) -> {
            throw new IllegalStateException("WhatsApp caído");
        };

        assertThatThrownBy(() -> service(limits(30, "30")).attend(text("PERSONA"))).isInstanceOf(IllegalStateException.class);

        assertThat(controls.questions().pending(BUSINESS.id())).hasSize(1);
        assertThat(noticeObjects).last()
                .isEqualTo(new BusinessNotice.MessageUnattended(pseudonymIn(BUSINESS.id()), true));
    }

    /** En salud, un fallo no deja nada en el panel (I10). */
    @Test
    void siFallaLaAtencionEnSaludNoQuedaNadaEnElPanel() {
        business = NORA_CON_CORREO;
        sender = (business, to, text) -> {
            throw new IllegalStateException("WhatsApp caído");
        };

        assertThatThrownBy(() -> service(limits(30, "30")).attend(text("Estoy embarazada, ¿puedo hacerme la keratina?")))
                .isInstanceOf(IllegalStateException.class);

        assertThat(controls.questions().pending(BUSINESS.id())).isEmpty();
        assertThat(noticeObjects).last().isEqualTo(new BusinessNotice.MessageUnattended(null, false));
    }

    /** Un número desconectado de la plataforma es del número, o sea de la base, también para sus demos. */
    @Test
    void elNumeroDesconectadoCallaTambienALasDemos() {
        demoOn(BUSINESS.id());
        AttendMessageService service = service(limits(30, "30"));
        service.attend(text("DEMO-peluqueria-lola"));
        sent.clear();
        controls.disconnections().record(BUSINESS.id(), new AccountDisconnection(AccountKind.PARTNER_REMOVED,
                DisconnectReason.ACCOUNT_DISCONNECTED, Initiator.USER, clock.instant()));

        AttentionResult result = service.attend(text("Hola"));

        assertThat(result).isEqualTo(new AttentionResult.Silenced("número desconectado de la plataforma"));
        assertThat(sent).isEmpty();
        assertThat(telemetry.of(Attention.class)).last().satisfies(attention -> {
            assertThat(attention.reason()).isEqualTo(Reason.NUMERO_DESCONECTADO);
            assertThat(attention.business()).isEqualTo(DEMO_BUSINESS);
        });
    }

    /** I12 con la demo de por medio: un atencion por cada mensaje_recibido, con el mismo negocio y la misma referencia. */
    @Test
    void cadaMensajeDeUnaDemoTieneSuMensajeRecibidoYSuAtencion() {
        demoOn(BUSINESS.id());
        AttendMessageService service = service(limits(30, "30"));
        IncomingMessage repeated = text("DEMO-peluqueria-lola");

        service.attend(repeated);
        service.attend(repeated);
        service.attend(text("¿Cuánto cuesta?"));
        service.attend(text("DEMO-no-existe"));
        service.attend(new IncomingMessage("wamid.audio", PHONE_NUMBER_ID, CONTACT, MessageType.AUDIO, null, clock.instant()));
        service.attend(new IncomingMessage("wamid.fuera", "999", CONTACT, MessageType.TEXT, "DEMO-peluqueria-lola", clock.instant()));

        List<MessageReceived> received = telemetry.of(MessageReceived.class);
        List<Attention> attentions = telemetry.of(Attention.class);
        assertThat(received).hasSize(6);
        assertThat(attentions).extracting(Attention::messageRef).containsExactlyElementsOf(received.stream().map(MessageReceived::messageRef).toList());
        assertThat(attentions).extracting(Attention::reason).containsExactly(Reason.DEMO_SALUDO, Reason.DUPLICADO, Reason.IA,
                Reason.IA, Reason.TIPO_NO_SOPORTADO, Reason.NUMERO_NO_REGISTRADO);
        // El negocio del mensaje recibido es el del atencion: el duplicado y el número desconocido, el que tenían.
        assertThat(received).extracting(MessageReceived::business).containsExactly(DEMO_BUSINESS, null, DEMO_BUSINESS,
                DEMO_BUSINESS, DEMO_BUSINESS, null);
        assertThat(attentions).extracting(Attention::business).containsExactly(DEMO_BUSINESS, null, DEMO_BUSINESS, DEMO_BUSINESS,
                DEMO_BUSINESS, null);
    }

    /** Si Firestore falla al resolver la demo, se atiende como la base y el log no lleva datos. */
    @Test
    void siFallaLaResolucionDeLaDemoSeAtiendeComoLaBaseConUnAvisoSinDatos() {
        demoOn(BUSINESS.id());
        InMemoryDemoLinkRepository broken = new InMemoryDemoLinkRepository() {
            @Override
            public Optional<String> demoOf(BusinessId base, ContactPseudonym contact, Instant now) {
                throw new IllegalStateException("Firestore caído: 34600000001 DEMO-peluqueria-lola");
            }
        };
        demos = new DemoResolver(new DemoSettings(BUSINESS.id(), Duration.ofDays(7), GREETING),
                new DemoProfiles(demoProfiles, profile -> null, DemoSettings.DEFAULT_PROFILE_TTL, clock), broken);
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(AttendMessageService.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender = new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            AttentionResult result = service(limits(30, "30")).attend(text("Hola"));

            assertThat(result).isEqualTo(new AttentionResult.Replied("claude-vertex"));
            assertThat(claude.lastRequest().instructions()).startsWith(BUSINESS.instructions());
            assertThat(telemetry.of(Attention.class)).singleElement().extracting(Attention::business).isEqualTo(BUSINESS.id());
            assertThat(appender.list).filteredOn(e -> e.getLevel() == ch.qos.logback.classic.Level.WARN).singleElement()
                    .satisfies(e -> assertThat(e.getFormattedMessage()).contains("No se pudo resolver la demo")
                            .doesNotContain("34600000001").doesNotContain("peluqueria").doesNotContain("Hola"));
        } finally {
            logger.detachAppender(appender);
        }
    }

    /** Si falla al escribir el vínculo, el código se atiende como un mensaje más de la base: ni vínculo ni saludo. */
    @Test
    void siFallaElVinculoElCodigoSeAtiendeComoLaBase() {
        demoOn(BUSINESS.id());
        InMemoryDemoLinkRepository broken = new InMemoryDemoLinkRepository() {
            @Override
            public void link(BusinessId base, ContactPseudonym contact, String demo, Instant until) {
                throw new IllegalStateException("Firestore caído");
            }
        };
        demos = new DemoResolver(new DemoSettings(BUSINESS.id(), Duration.ofDays(7), GREETING),
                new DemoProfiles(demoProfiles, profile -> new Business(profile.businessId(), "Lola", PHONE_NUMBER_ID, "x", "y"),
                        DemoSettings.DEFAULT_PROFILE_TTL, clock), broken);

        AttentionResult result = service(limits(30, "30")).attend(text("DEMO-peluqueria-lola"));

        assertThat(result).isInstanceOf(AttentionResult.Replied.class);
        assertThat(telemetry.of(Attention.class)).singleElement().extracting(Attention::business).isEqualTo(BUSINESS.id());
        assertThat(sent).doesNotContain(GREETING);
    }

    // El gasto y la caducidad de las demos (decidido por Pablo el 5/11/2026): «2 € al mes por demo, 20 € al mes entre
    // todas, y cada perfil de demo deja de funcionar a los 30 días de subirlo».

    private IncomingMessage textFrom(ContactId contact, String body) {
        return new IncomingMessage("wamid." + (++sequence), PHONE_NUMBER_ID, contact, MessageType.TEXT, body, clock.instant());
    }

    /**
     * Cada demo tiene su presupuesto de 2 € con el modo corto y el tope duro de siempre (al 200 %, 4 €): a los 4 € contesta
     * la respuesta fija de su ficha y avisa a Pablo. El negocio base, con su presupuesto, sigue con la IA.
     */
    @Test
    void cadaDemoTieneSuPresupuestoDe2EurosYSuTopeDuroDe4() {
        demoOn(BUSINESS.id());
        AttendMessageService service = service(new QuotaLimits(30, new BigDecimal("10"), 80, 200));
        service.attend(text("DEMO-peluqueria-lola"));

        usage.addDemoUsage(DEMO_BUSINESS, BUSINESS.id(), MONTH, 0, new BigDecimal("2"));
        service.attend(text("¿Cuánto cuesta un corte?"));
        assertThat(claude.lastRequest().maxOutputTokens()).as("a los 2 €, respuestas cortas").isEqualTo(150);
        assertThat(operatorNotices).last().asString().contains("agotado").contains("de 2 €");

        usage.addDemoUsage(DEMO_BUSINESS, BUSINESS.id(), MONTH, 0, new BigDecimal("2"));
        sent.clear();
        AttentionResult result = service.attend(text("¿Y un tinte?"));

        assertThat(result).isEqualTo(new AttentionResult.CannedReplied("tope de presupuesto"));
        assertThat(sent).containsExactly(DEMO_FALLBACK);
        assertThat(claude.calls()).isEqualTo(1);
        assertThat(operatorNotices).last().asString().contains("Tope duro").contains("de 4 €");
        assertThat(operatorSubjects).last().isEqualTo("Presupuesto de Peluquería Lola");
        assertThat(telemetry.of(QuotaCrossed.class)).filteredOn(q -> q.kind() == QuotaKind.PRESUPUESTO_CORTE).singleElement()
                .satisfies(cut -> {
                    assertThat(cut.business()).isEqualTo(DEMO_BUSINESS);
                    assertThat(cut.threshold()).isEqualByComparingTo("4");
                });
        assertThat(telemetry.of(Attention.class)).last().extracting(Attention::reason).isEqualTo(Reason.PRESUPUESTO_AGOTADO);

        // El negocio base tiene su presupuesto: otro contacto suyo sigue con la IA, sin modo corto.
        assertThat(service.attend(textFrom(new ContactId("34600000002"), "Hola"))).isInstanceOf(AttentionResult.Replied.class);
        assertThat(claude.lastRequest().maxOutputTokens()).isEqualTo(400);
    }

    /**
     * Las demos juntas, con el negocio base, gastan como mucho 20 € al mes: pasado eso, las dos demos y el base contestan
     * la respuesta fija, aunque ninguna demo haya llegado a su tope. A Pablo le llega un aviso, uno al mes.
     */
    @Test
    void entreDosDemosYElBaseHayUnTopeDe20EurosAlMes() {
        demoOn(BUSINESS.id());
        demoProfiles.save(new DemoProfile("barberia-sur", 1, "Eres el asistente de Barbería Sur.", clock.instant()));
        BusinessId sur = new BusinessId("demo-barberia-sur");
        ContactId other = new ContactId("34600000002");
        ContactId third = new ContactId("34600000003");
        // El base con 30 € de presupuesto: lo que lo corta aquí es el tope de las demos, no el suyo.
        AttendMessageService service = service(new QuotaLimits(30, new BigDecimal("30"), 80, 200));
        service.attend(text("DEMO-peluqueria-lola"));
        service.attend(textFrom(other, "DEMO-barberia-sur"));
        // 3,90 € cada demo (por debajo de sus 4 €) y 12,19 € el base: 19,99 € en el número.
        usage.addDemoUsage(DEMO_BUSINESS, BUSINESS.id(), MONTH, 0, new BigDecimal("3.9"));
        usage.addDemoUsage(sur, BUSINESS.id(), MONTH, 0, new BigDecimal("3.9"));
        usage.addBusinessUsage(BUSINESS.id(), MONTH, 0, new BigDecimal("12.19"));

        assertThat(service.attend(text("¿Cuánto cuesta un corte?"))).isInstanceOf(AttentionResult.Replied.class);
        usage.addDemoUsage(sur, BUSINESS.id(), MONTH, 0, new BigDecimal("0.01"));
        sent.clear();

        AttentionResult lola = service.attend(text("¿Y un tinte?"));
        AttentionResult inSur = service.attend(textFrom(other, "¿Y un afeitado?"));
        AttentionResult inBase = service.attend(textFrom(third, "Hola"));

        assertThat(List.of(lola, inSur)).containsOnly(new AttentionResult.CannedReplied("tope de presupuesto de las demos"));
        assertThat(inBase).isEqualTo(new AttentionResult.CannedReplied("tope de presupuesto de las demos"));
        assertThat(sent).containsExactly(DEMO_FALLBACK, DEMO_FALLBACK, BUSINESS.fallbackReply());
        assertThat(claude.calls()).as("solo la pregunta de antes del tope").isEqualTo(1);
        assertThat(operatorNotices).filteredOn(text -> text.startsWith("Tope del mes de las demos")).singleElement().asString()
                .contains("de 20 € entre todas");
        assertThat(telemetry.of(QuotaCrossed.class)).filteredOn(q -> q.kind() == QuotaKind.PRESUPUESTO_CORTE).singleElement()
                .satisfies(cut -> {
                    assertThat(cut.business()).as("el del número").isEqualTo(BUSINESS.id());
                    assertThat(cut.contact()).isNull();
                    assertThat(cut.threshold()).isEqualByComparingTo("20");
                    assertThat(cut.value()).isGreaterThanOrEqualTo(new BigDecimal("20"));
                });
        assertThat(telemetry.of(Attention.class)).extracting(Attention::business).endsWith(DEMO_BUSINESS, sur, BUSINESS.id());
        assertThat(telemetry.of(Attention.class)).extracting(Attention::reason).endsWith(Reason.PRESUPUESTO_AGOTADO,
                Reason.PRESUPUESTO_AGOTADO, Reason.PRESUPUESTO_AGOTADO);
        assertThat(telemetry.of(WhatsAppSend.class)).extracting(WhatsAppSend::reason).endsWith(SendReason.FIJA_PRESUPUESTO,
                SendReason.FIJA_PRESUPUESTO, SendReason.FIJA_PRESUPUESTO);
    }

    /**
     * Las 1.000 respuestas gratis de Meta son del número: con las del mes ya gastadas por el base, las 121 de la demo son
     * de pago (2,0086 €) y la demo pasa a modo corto, aunque ella sola no llegue a 1.000. Lo que envía cuenta en ella y
     * en el total de las demos del número.
     */
    @Test
    void lasRespuestasGratisDeMetaDeUnaDemoSonLasDelNumero() {
        demoOn(BUSINESS.id());
        AttendMessageService service = service(new QuotaLimits(30, new BigDecimal("10"), 80, 200));
        usage.addBusinessUsage(BUSINESS.id(), MONTH, 1000, BigDecimal.ZERO);
        service.attend(text("DEMO-peluqueria-lola"));
        usage.addDemoUsage(DEMO_BUSINESS, BUSINESS.id(), MONTH, 120, BigDecimal.ZERO);

        service.attend(text("¿Cuánto cuesta un corte?"));

        assertThat(claude.lastRequest().maxOutputTokens()).isEqualTo(150);
        assertThat(usage.businessUsage(DEMO_BUSINESS, MONTH).replies()).isEqualTo(122);
        assertThat(usage.demosUsage(BUSINESS.id(), MONTH).replies()).isEqualTo(122);
        assertThat(usage.businessUsage(BUSINESS.id(), MONTH).replies()).as("el base no suma lo de la demo").isEqualTo(1000);
    }

    /** Un perfil subido hace 30 días es como uno borrado: su código no abre nada y el mensaje lo contesta el base. */
    @Test
    void elCodigoDeUnPerfilSubidoHace30DiasNoAbreNada() {
        demoOn(BUSINESS.id());
        demoProfiles.save(new DemoProfile(DEMO_ID, 1, DEMO_INSTRUCTIONS, clock.instant().minus(Duration.ofDays(30))));

        AttentionResult result = service(limits(30, "30")).attend(text("Hola, quiero ver mi demo: DEMO-peluqueria-lola"));

        assertThat(result).isEqualTo(new AttentionResult.Replied("claude-vertex"));
        assertThat(claude.lastRequest().instructions()).startsWith(BUSINESS.instructions());
        assertThat(demoLinks.demoOf(BUSINESS.id(), pseudonymIn(BUSINESS.id()), clock.instant())).isEmpty();
        assertThat(operatorSubjects).as("ni el aviso de demo abierta").isEmpty();
        assertThat(telemetry.of(Attention.class)).singleElement().extracting(Attention::business).isEqualTo(BUSINESS.id());
    }

    /**
     * Quien tiene la demo abierta vuelve al base con su siguiente mensaje cuando el perfil cumple 30 días, aunque su
     * vínculo dure más: lo abrió otra vez el día 24, y el vínculo llega al 31.
     */
    @Test
    void quienTieneLaDemoAbiertaVuelveAlBaseCuandoElPerfilCumple30Dias() {
        demoOn(BUSINESS.id());
        AttendMessageService service = service(limits(30, "30"));
        service.attend(text("DEMO-peluqueria-lola"));
        clock.advance(Duration.ofDays(24));
        service.attend(text("DEMO-peluqueria-lola"));
        clock.advance(Duration.ofDays(6).minusSeconds(1));
        service.attend(text("Todavía en la demo"));
        assertThat(claude.lastRequest().instructions()).startsWith(DEMO_INSTRUCTIONS);

        clock.advance(Duration.ofSeconds(1));
        service.attend(text("¿Sigues ahí?"));

        assertThat(claude.lastRequest().instructions()).startsWith(BUSINESS.instructions());
        assertThat(telemetry.of(Attention.class)).last().extracting(Attention::business).isEqualTo(BUSINESS.id());
        assertThat(demoLinks.demoOf(BUSINESS.id(), pseudonymIn(BUSINESS.id()), clock.instant()))
                .as("el vínculo sigue: lo que ya no vale es el perfil").contains(DEMO_ID);
    }

    /** Subirlo otra vez (demo-prd.sh) renueva la fecha: el mismo código vuelve a abrir la demo en un minuto como mucho. */
    @Test
    void subirElPerfilOtraVezLoRenueva() {
        demoOn(BUSINESS.id());
        AttendMessageService service = service(limits(30, "30"));
        clock.advance(Duration.ofDays(30));
        service.attend(text("DEMO-peluqueria-lola"));
        assertThat(claude.lastRequest().instructions()).as("caducado").startsWith(BUSINESS.instructions());

        demoProfiles.save(new DemoProfile(DEMO_ID, 2, DEMO_INSTRUCTIONS, clock.instant()));
        clock.advance(DemoProfiles.TTL);
        sent.clear();

        assertThat(service.attend(text("DEMO-peluqueria-lola"))).isEqualTo(new AttentionResult.CannedReplied("saludo de la demo"));
        assertThat(sent).containsExactly(GREETING);
        assertThat(demoLinks.demoOf(BUSINESS.id(), pseudonymIn(BUSINESS.id()), clock.instant())).contains(DEMO_ID);
    }

    private static ModelPrice price(String input, String output) {
        return new ModelPrice(new BigDecimal(input), BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal(output));
    }

    private static ReplySettings replySettings(String aiNotice, String apology) {
        return new ReplySettings(400, 150, "Ahora mismo solo leo mensajes escritos. ¿Me lo escribes?",
                Duration.ofMinutes(1430), aiNotice, apology, Duration.ofMinutes(15));
    }

    private static QuotaLimits limits(int maxMessages, String budget) {
        return new QuotaLimits(maxMessages, new BigDecimal(budget), 80);
    }

    private IncomingMessage text(String body) {
        return new IncomingMessage("wamid." + (++sequence), PHONE_NUMBER_ID, CONTACT, MessageType.TEXT, body, clock.instant());
    }

    /** La hora del último mensaje de cada contacto, para la ventana de 24 h de los recordatorios. */
    @Test
    void apuntaLaHoraDelUltimoMensajeDeCadaContacto() {
        claude.thenReply("Hola");
        AttendMessageService service = service(limits(30, "30"));

        service.attend(text("Hola"));

        assertThat(activity.lastInboundAt(BUSINESS.id(), pseudonymizer.pseudonymOf(BUSINESS.id(), CONTACT))).contains(clock.instant());
    }

    // El saludo (docs/agenda-citas.md, 3.8): solo delante de la tarjeta de la cita y solo a quien saluda.

    /** Lo que ha mandado el asistente con su forma (texto, botones o lista), para ver el saludo delante de la tarjeta. */
    private final List<OutgoingMessage> sentMessages = new ArrayList<>();

    /** El negocio con la agenda de Barbería Centro (vacía) y un emisor que guarda también botones y listas. */
    private void withAgenda() {
        business = new Business(BUSINESS.id(), "Estudio Nora", PHONE_NUMBER_ID, BUSINESS.instructions(),
                BUSINESS.fallbackReply(), null, null, AgendaFixtures.barberiaCentro());
        booking = new BookingService(new InMemoryAgenda(), new InMemoryProposalRepository(), usage,
                (b, notice) -> businessNotices.add(notice.ownerText()), new InMemoryConsentRepository(), telemetry, clock,
                ZoneId.of("Europe/Madrid"));
        sender = new WhatsAppSender() {
            @Override
            public Optional<String> sendText(Business to, ContactId contact, String text) {
                return sendInteractive(to, contact, new OutgoingMessage.Text(text));
            }

            @Override
            public Optional<String> sendInteractive(Business to, ContactId contact,
                    OutgoingMessage message) {
                sent.add(message.body());
                sentMessages.add(message);
                return Optional.of("wamid.salida." + sent.size());
            }
        };
    }

    /** Hoy es miércoles 14/10/2026 a las 12:00 en Madrid: «mañana a las 18:00» es el jueves 15, libre en la agenda vacía. */
    @Test
    void quienSaludaYPideHuecoRecibeElAvisoDeIaElSaludoYLaTarjeta() {
        withAgenda();
        AttendMessageService service = service(limits(30, "30"), replySettings("Soy el asistente de {negocio}.", null));

        AttentionResult result = service.attend(text("Hola, ¿tenéis hueco mañana a las 18:00 para corte y barba?"));

        assertThat(result).isInstanceOf(AttentionResult.BookingReplied.class);
        assertThat(sentMessages).singleElement().isInstanceOfSatisfying(OutgoingMessage.Buttons.class, card -> {
            assertThat(card.body()).startsWith("Soy el asistente de Estudio Nora.\n\n¡Hola!\n\nCorte y barba")
                    .contains("18:00").endsWith("¿Te la reservo?");
            assertThat(card.buttons()).extracting(OutgoingMessage.Button::title)
                    .containsExactly("Reservar", "Otra hora", "No, gracias");
        });
        assertThat(claude.calls()).isZero();
        assertThat(telemetry.of(Attention.class)).singleElement().satisfies(attention -> {
            assertThat(attention.reason()).isEqualTo(Reason.CITA);
            assertThat(attention.aiNotice()).isTrue();
        });
    }

    /** La misma frase sin «Hola, »: el aviso de IA y la tarjeta, sin saludo. */
    @Test
    void quienNoSaludaNoRecibeSaludo() {
        withAgenda();
        AttendMessageService service = service(limits(30, "30"), replySettings("Soy el asistente de {negocio}.", null));

        service.attend(text("¿Tenéis hueco mañana a las 18:00 para corte y barba?"));

        assertThat(sentMessages).singleElement().satisfies(card -> {
            assertThat(card.body()).startsWith("Soy el asistente de Estudio Nora.\n\nCorte y barba").contains("18:00");
            assertThat(card.body()).doesNotContain("¡Hola!", "¡Buenas");
        });
    }

    /** Sin aviso de IA (ya se dio), el saludo abre la respuesta; y devuelve el saludo que el cliente ha dicho. */
    @Test
    void enElSegundoMensajeElSaludoVaSinAvisoDeIa() {
        withAgenda();
        AttendMessageService service = service(limits(30, "30"), replySettings("Soy el asistente de {negocio}.", null));
        service.attend(text("¿Tenéis hueco mañana a las 18:00 para corte y barba?"));
        clock.advance(Duration.ofMinutes(1));

        service.attend(text("Buenas tardes, ¿tenéis hueco mañana a las 18:00 para corte y barba?"));

        assertThat(sentMessages).hasSize(2);
        assertThat(sentMessages.getLast().body()).startsWith("¡Buenas tardes!\n\nCorte y barba").doesNotContain("Soy el asistente");
    }

    /** Un mensaje que es solo «Hola» no pide nada a la agenda: lo contesta la IA, que saluda y se presenta. */
    @Test
    void unMensajeQueSoloSaludaLoContestaLaIa() {
        withAgenda();
        AttendMessageService service = service(limits(30, "30"));

        service.attend(text("Hola"));

        assertThat(claude.calls()).isEqualTo(1);
        assertThat(sent).containsExactly("respuesta de claude-vertex");
    }

    /** La IA devuelve el saludo por la norma de RULES; el código no le añade nada a su respuesta. */
    @Test
    void alaRespuestaDeLaIaElCodigoNoLeAnadeSaludo() {
        AttendMessageService service = service(limits(30, "30"));

        service.attend(text("Hola, ¿cuánto cuesta un facial?"));

        assertThat(sent).containsExactly("respuesta de claude-vertex");
        assertThat(claude.lastRequest().customerMessage()).isEqualTo("Hola, ¿cuánto cuesta un facial?");
        assertThat(claude.lastRequest().instructions()).endsWith(ConversationPrompt.RULES);
    }

    /** PERSONA con un saludo delante: el mismo traspaso de siempre, con el mismo texto fijo y sin saludo del código. */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"Hola, PERSONA", "¡Buenas! Persona.", "Buenos días, persona", "Buenas, quiero hablar con alguien",
            "Hola, quiero hablar con una persona"})
    void unSaludoDelanteDePersonaNoCambiaLaRespuestaFija(String message) {
        AttendMessageService service = service(limits(30, "30"), replySettings("Hola, soy la IA de {negocio}.", null));

        AttentionResult result = service.attend(text(message));

        assertThat(result).isEqualTo(new AttentionResult.Delegated("el cliente pide una persona"));
        assertThat(sent).containsExactly("Hola, soy la IA de Estudio Nora.\n\n"
                + ReplySettings.DEFAULT_HANDOFF_REPLY.replace("{negocio}", "Estudio Nora").replace("{cuando}", ""));
        assertThat(sent.getFirst()).doesNotContain("¡");
        assertThat(claude.calls()).isZero();
        assertThat(telemetry.of(Attention.class)).singleElement().extracting(Attention::reason).isEqualTo(Reason.PERSONA);
        assertThat(pauses.pausedUntil(BUSINESS.id(), pseudonymizer.pseudonymOf(BUSINESS.id(), CONTACT))).isPresent();
    }

    /** El tope de presupuesto contesta la respuesta fija de siempre aunque el cliente salude. */
    @Test
    void laRespuestaFijaDelTopeDePresupuestoNoLlevaSaludo() {
        usage.addBusinessUsage(BUSINESS.id(), MONTH, 0, new BigDecimal("45"));

        service(limits(30, "30")).attend(text("Hola, ¿tenéis parking?"));

        assertThat(sent).containsExactly(BUSINESS.fallbackReply());
    }

    /** Lo mismo con la respuesta prudente de «no lo sé»: el saludo no la cambia. */
    @Test
    void laRespuestaPrudenteDeNoLoSeNoLlevaSaludo() {
        claude.replyingWith("[NO_SE]");

        service(limits(30, "30")).attend(text("Buenas tardes, ¿hacéis tatuajes?"));

        assertThat(sent).containsExactly(ReplySettings.DEFAULT_UNKNOWN_REPLY.replace("{negocio}", "Estudio Nora"));
    }
}
