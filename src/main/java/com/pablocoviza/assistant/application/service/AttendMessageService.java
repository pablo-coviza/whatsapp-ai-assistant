package com.pablocoviza.assistant.application.service;

import com.pablocoviza.assistant.application.port.in.AttendMessageUseCase;
import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.port.out.BusinessNotifier;
import com.pablocoviza.assistant.application.port.out.BusinessRepository;
import com.pablocoviza.assistant.application.port.out.ContactActivityRepository;
import com.pablocoviza.assistant.application.port.out.ContactPauseRepository;
import com.pablocoviza.assistant.application.port.out.ConversationRepository;
import com.pablocoviza.assistant.application.port.out.OperatorNotifier;
import com.pablocoviza.assistant.application.port.out.ProcessedMessageRepository;
import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.application.port.out.WhatsAppSendException;
import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.application.service.booking.BookingService;
import com.pablocoviza.assistant.application.settings.ConversationSettings;
import com.pablocoviza.assistant.application.settings.EnglishTexts;
import com.pablocoviza.assistant.application.settings.QuotaLimits;
import com.pablocoviza.assistant.application.settings.ReplySettings;
import com.pablocoviza.assistant.application.settings.VoiceSettings;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.AiAttempt;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Attention;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.BusinessPause;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.GuardRule;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.MessageKind;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.MessageReceived;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Origin;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Outcome;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.PauseKind;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaCrossed;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaKind;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaUnit;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Reason;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.ReplyMode;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.SendKind;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.SendReason;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.SendResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.WhatsAppSend;
import com.pablocoviza.assistant.domain.agenda.AgendaCustomer;
import com.pablocoviza.assistant.domain.agenda.BookableService;
import com.pablocoviza.assistant.domain.model.AiRequest;
import com.pablocoviza.assistant.domain.model.AiResponse;
import com.pablocoviza.assistant.domain.model.AttentionResult;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.BusinessMonthlyUsage;
import com.pablocoviza.assistant.domain.model.BusinessNotice;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.Excerpt;
import com.pablocoviza.assistant.domain.model.HandoffReason;
import com.pablocoviza.assistant.domain.model.ConversationTurn;
import com.pablocoviza.assistant.domain.model.IncomingMessage;
import com.pablocoviza.assistant.domain.model.LearnedAnswer;
import com.pablocoviza.assistant.domain.model.SharedLink;
import com.pablocoviza.assistant.domain.model.MessageType;
import com.pablocoviza.assistant.domain.model.OperatorNotice;
import com.pablocoviza.assistant.domain.model.OutgoingMessage;
import com.pablocoviza.assistant.domain.model.QuotaDecision;
import com.pablocoviza.assistant.domain.model.TokenUsage;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Atiende un mensaje entrante: descarta reenvíos, pasa al negocio lo que
 * llega fuera de la ventana de respuesta, aplica cuotas, pide la respuesta a
 * la cadena de modelos y registra el coste. Si el negocio ha contestado a mano
 * a ese contacto hace poco (coexistencia), el mensaje se procesa igual pero no
 * se contesta; y si Meta ha avisado de que el número del negocio se ha desconectado de la plataforma, no se contesta
 * a nadie hasta que se reconecte. En un negocio con agenda, las pulsaciones y los textos de cita
 * los atiende la cita (BookingService), sin la IA. La IA recibe los últimos
 * turnos de las 24 h (ConversationRepository) y su respuesta pasa por el
 * validador (ReplyGuard) antes de salir: si no lo sabe o el validador la para
 * dos veces, sale la respuesta prudente y el asistente se calla con el cliente.
 * En el número del negocio de la demo pública (docs/demo-por-contacto.md), el contacto que manda «DEMO-&lt;id&gt;» queda
 * vinculado a ese perfil y se le atiende, con todo lo demás igual, como si el negocio fuera «demo-&lt;id&gt;»; con dos
 * diferencias: al abrir la demo se avisa a Pablo, y donde un negocio de verdad pasaría el mensaje al negocio y se
 * callaría (PERSONA, una queja, un tema de salud, la IA que no lo sabe) la demo lo cuenta y sigue contestando. Su
 * presupuesto es el de una demo, y el número de la demo entero tiene su tope del mes (QuotaPolicy).
 * Al cliente que escribe en inglés se le contesta en inglés (ReplyLanguage, 12/12/2026): los textos fijos salen de
 * EnglishTexts y la IA recibe la norma de idioma detrás de las fijas. La cita sigue entendiéndose solo en castellano.
 * Nunca registra el texto de los mensajes en los logs.
 */
public class AttendMessageService implements AttendMessageUseCase {

    private static final Logger log = LoggerFactory.getLogger(AttendMessageService.class);
    /** Avisos por contacto (persona, queja, consulta, abuso) por negocio y hora; después, uno de que hay más. */
    public static final int MAX_CONTACT_NOTICES_PER_HOUR = 5;
    /** Lo que espera un cliente de WhatsApp a la cadena de IA entera, aunque fallen todos los proveedores. */
    static final Duration AI_DEADLINE = Duration.ofSeconds(25);
    /** El esquema admite hasta 10 minutos de desfase de relojes hacia atrás. */
    private static final long MIN_WEBHOOK_DELAY_MS = -600_000;
    /** Saturado por debajo de 9 dígitos, que es lo que busca la revisión de teléfonos en los logs. */
    private static final long MAX_WEBHOOK_DELAY_MS = 99_999_999;
    /** La repregunta de una nota de voz vale 10 minutos: pasados, la siguiente que no se entienda vuelve a preguntar. */
    static final Duration REASK_WINDOW = Duration.ofMinutes(10);
    /** Una nota mandada en los 30 s siguientes a la repregunta es otro trozo de la misma ráfaga, no una segunda vez. */
    static final Duration REASK_GRACE = Duration.ofSeconds(30);
    /** Los textos fijos para el cliente que escribe en inglés. */
    private static final EnglishTexts ENGLISH = EnglishTexts.DEFAULT;
    /** Los de la voz, con la misma forma que los castellanos. */
    private static final VoiceSettings.Texts VOICE_ENGLISH = new VoiceSettings.Texts(ENGLISH.mediaFailed(),
            ENGLISH.audioFailed(), ENGLISH.audioTooLong(), ENGLISH.audioTooLongDemo(), ENGLISH.audioUnclear(),
            ENGLISH.audioCap(), ENGLISH.audioUnavailable(), ENGLISH.audioUnsubscribe());

    private final ProcessedMessageRepository processedMessages;
    private final Pseudonymizer pseudonymizer;
    private final BusinessRepository businesses;
    private final ContactPauseRepository pauses;
    private final QuotaPolicy quotaPolicy;
    private final AiProviderChain chain;
    private final WhatsAppSender sender;
    private final UsageRepository usage;
    private final CostCalculator costs;
    private final BusinessNotifier businessNotifier;
    private final OperatorNotifier operatorNotifier;
    private final QuotaLimits limits;
    private final ReplySettings replySettings;
    private final Clock clock;
    private final AttentionTelemetry telemetry;
    private final BookingService booking;
    private final ContactActivityRepository activity;
    private final BudgetNotices budgetNotices;
    private final ConversationRepository conversations;
    private final ConversationSettings conversation;
    private final BusinessControls controls;
    private final DemoResolver demos;
    private final VoiceSettings voice;
    private final VoiceNoteService voiceNotes;
    private final VoiceSwitch voiceSwitch;

    public AttendMessageService(
            ProcessedMessageRepository processedMessages,
            Pseudonymizer pseudonymizer,
            BusinessRepository businesses,
            ContactPauseRepository pauses,
            QuotaPolicy quotaPolicy,
            AiProviderChain chain,
            WhatsAppSender sender,
            UsageRepository usage,
            CostCalculator costs,
            BusinessNotifier businessNotifier,
            OperatorNotifier operatorNotifier,
            QuotaLimits limits,
            ReplySettings replySettings,
            Clock clock,
            AttentionTelemetry telemetry,
            BookingService booking,
            ConversationRepository conversations,
            ConversationSettings conversation,
            ContactActivityRepository activity) {
        this(processedMessages, pseudonymizer, businesses, pauses, quotaPolicy, chain, sender, usage, costs, businessNotifier,
                operatorNotifier, limits, replySettings, clock, telemetry, booking, conversations, conversation, activity, null);
    }

    /** controls: lo que el negocio gobierna desde su panel (docs/panel-negocio.md, 5); null, sin panel. */
    public AttendMessageService(
            ProcessedMessageRepository processedMessages,
            Pseudonymizer pseudonymizer,
            BusinessRepository businesses,
            ContactPauseRepository pauses,
            QuotaPolicy quotaPolicy,
            AiProviderChain chain,
            WhatsAppSender sender,
            UsageRepository usage,
            CostCalculator costs,
            BusinessNotifier businessNotifier,
            OperatorNotifier operatorNotifier,
            QuotaLimits limits,
            ReplySettings replySettings,
            Clock clock,
            AttentionTelemetry telemetry,
            BookingService booking,
            ConversationRepository conversations,
            ConversationSettings conversation,
            ContactActivityRepository activity,
            BusinessControls controls) {
        this(processedMessages, pseudonymizer, businesses, pauses, quotaPolicy, chain, sender, usage, costs, businessNotifier,
                operatorNotifier, limits, replySettings, clock, telemetry, booking, conversations, conversation, activity,
                controls, null);
    }

    /** demos: la demo por contacto (docs/demo-por-contacto.md); null, sin ella. */
    public AttendMessageService(
            ProcessedMessageRepository processedMessages,
            Pseudonymizer pseudonymizer,
            BusinessRepository businesses,
            ContactPauseRepository pauses,
            QuotaPolicy quotaPolicy,
            AiProviderChain chain,
            WhatsAppSender sender,
            UsageRepository usage,
            CostCalculator costs,
            BusinessNotifier businessNotifier,
            OperatorNotifier operatorNotifier,
            QuotaLimits limits,
            ReplySettings replySettings,
            Clock clock,
            AttentionTelemetry telemetry,
            BookingService booking,
            ConversationRepository conversations,
            ConversationSettings conversation,
            ContactActivityRepository activity,
            BusinessControls controls,
            DemoResolver demos) {
        this(processedMessages, pseudonymizer, businesses, pauses, quotaPolicy, chain, sender, usage, costs, businessNotifier,
                operatorNotifier, limits, replySettings, clock, telemetry, booking, conversations, conversation, activity,
                controls, demos, VoiceSettings.OFF);
    }

    /** voice: las notas de voz entrantes (docs/voz/03-diseno.md); apagadas, un audio sigue el camino de siempre. */
    public AttendMessageService(
            ProcessedMessageRepository processedMessages,
            Pseudonymizer pseudonymizer,
            BusinessRepository businesses,
            ContactPauseRepository pauses,
            QuotaPolicy quotaPolicy,
            AiProviderChain chain,
            WhatsAppSender sender,
            UsageRepository usage,
            CostCalculator costs,
            BusinessNotifier businessNotifier,
            OperatorNotifier operatorNotifier,
            QuotaLimits limits,
            ReplySettings replySettings,
            Clock clock,
            AttentionTelemetry telemetry,
            BookingService booking,
            ConversationRepository conversations,
            ConversationSettings conversation,
            ContactActivityRepository activity,
            BusinessControls controls,
            DemoResolver demos,
            VoiceSettings voice) {
        this(processedMessages, pseudonymizer, businesses, pauses, quotaPolicy, chain, sender, usage, costs, businessNotifier,
                operatorNotifier, limits, replySettings, clock, telemetry, booking, conversations, conversation, activity,
                controls, demos, voice, null);
    }

    /**
     * voiceNotes: la etapa de voz, que descarga y transcribe las notas (docs/voz/03-diseno.md, apartado 2); null,
     * los audios siguen el camino de siempre aunque la voz esté encendida.
     */
    public AttendMessageService(
            ProcessedMessageRepository processedMessages,
            Pseudonymizer pseudonymizer,
            BusinessRepository businesses,
            ContactPauseRepository pauses,
            QuotaPolicy quotaPolicy,
            AiProviderChain chain,
            WhatsAppSender sender,
            UsageRepository usage,
            CostCalculator costs,
            BusinessNotifier businessNotifier,
            OperatorNotifier operatorNotifier,
            QuotaLimits limits,
            ReplySettings replySettings,
            Clock clock,
            AttentionTelemetry telemetry,
            BookingService booking,
            ConversationRepository conversations,
            ConversationSettings conversation,
            ContactActivityRepository activity,
            BusinessControls controls,
            DemoResolver demos,
            VoiceSettings voice,
            VoiceNoteService voiceNotes) {
        this(processedMessages, pseudonymizer, businesses, pauses, quotaPolicy, chain, sender, usage, costs, businessNotifier,
                operatorNotifier, limits, replySettings, clock, telemetry, booking, conversations, conversation, activity,
                controls, demos, voice, voiceNotes, null);
    }

    /**
     * voiceSwitch: el interruptor de la voz de cada negocio (docs/voz/03-diseno.md, 3.14); null, sin interruptor por
     * negocio: manda solo el general (voice.enabled), como en los tests que no lo miran.
     */
    public AttendMessageService(
            ProcessedMessageRepository processedMessages,
            Pseudonymizer pseudonymizer,
            BusinessRepository businesses,
            ContactPauseRepository pauses,
            QuotaPolicy quotaPolicy,
            AiProviderChain chain,
            WhatsAppSender sender,
            UsageRepository usage,
            CostCalculator costs,
            BusinessNotifier businessNotifier,
            OperatorNotifier operatorNotifier,
            QuotaLimits limits,
            ReplySettings replySettings,
            Clock clock,
            AttentionTelemetry telemetry,
            BookingService booking,
            ConversationRepository conversations,
            ConversationSettings conversation,
            ContactActivityRepository activity,
            BusinessControls controls,
            DemoResolver demos,
            VoiceSettings voice,
            VoiceNoteService voiceNotes,
            VoiceSwitch voiceSwitch) {
        this.processedMessages = processedMessages;
        this.pseudonymizer = pseudonymizer;
        this.businesses = businesses;
        this.pauses = pauses;
        this.quotaPolicy = quotaPolicy;
        this.chain = chain;
        this.sender = sender;
        this.usage = usage;
        this.costs = costs;
        this.businessNotifier = businessNotifier;
        this.operatorNotifier = operatorNotifier;
        this.limits = limits;
        this.replySettings = replySettings;
        this.clock = clock;
        this.telemetry = telemetry;
        this.activity = activity;
        this.budgetNotices = new BudgetNotices(usage, costs, businessNotifier, operatorNotifier, telemetry);
        this.booking = booking;
        this.conversations = conversations;
        this.conversation = conversation;
        this.controls = controls;
        this.demos = demos;
        this.voice = voice == null ? VoiceSettings.OFF : voice;
        this.voiceNotes = voiceNotes;
        this.voiceSwitch = voiceSwitch == null ? new VoiceSwitch(business -> Optional.of(true), clock) : voiceSwitch;
    }

    /**
     * En el log solo va la referencia del mensaje: el wamid lleva el teléfono
     * codificado. Emite exactamente un evento atencion por mensaje, también si
     * algo falla (invariante I12).
     */
    @Override
    public AttentionResult attend(IncomingMessage message) {
        Trace trace = new Trace(pseudonymizer.messageRef(message.messageId()), clock.instant());
        try {
            AttentionResult result = attend(message, trace);
            log.info("Mensaje {} atendido: {}", trace.ref, result);
            return result;
        } catch (RuntimeException e) {
            log.error("Error atendiendo el mensaje {}: {}", trace.ref, SafeErrors.describe(e));
            trace.fail(e);
            warnUnattended(trace, message);
            throw e;
        } finally {
            telemetry.record(trace.attention());
        }
    }

    /**
     * El mensaje no se ha podido atender (un fallo nuestro, de Firestore o de Meta al enviar) y Meta no lo reintenta:
     * el negocio recibe un aviso por hora para contestarlo él (revisión del 29/10/2026: antes se perdía en silencio; la
     * alerta «Mensajes sin atender» de infra/modulos/observabilidad avisa a Pablo). Nunca lanza: el error de verdad es
     * el de la atención. El mensaje queda también como consulta en el panel, para que un negocio sin app pueda
     * contestarle (21/11/2026), si no lo estaba ya; nunca en salud ni en una nota de voz, de la que aún no se sabe si
     * habla de salud (I10).
     */
    private void warnUnattended(Trace trace, IncomingMessage message) {
        if (trace.resolved == null) {
            return;
        }
        try {
            boolean inPanel = trace.questionRegistered
                    || (!trace.hideContact && !trace.anonymousReceived && controls != null
                            && PanelQuestions.registerIfPanel(controls.questions(), trace.resolved, trace.contact,
                                    message.contact(), clock.instant()));
            notifyHourly(trace.resolved,
                    new BusinessNotice.MessageUnattended(trace.hideContact ? null : trace.contact, inPanel));
        } catch (RuntimeException e) {
            log.warn("No se pudo avisar al negocio del mensaje sin atender: {}", SafeErrors.describe(e));
        }
    }

    private AttentionResult attend(IncomingMessage incoming, Trace trace) {
        // message cambia si es una nota de voz: tras transcribirla es un texto con lo que dijo el cliente.
        IncomingMessage message = incoming;
        // Lo que dura la nota de voz, una vez escuchada: dice cuándo se empezó a grabar (la repregunta de 3.8).
        Duration noteDuration = Duration.ZERO;
        // Sin timestamp legible, la retención se cuenta desde ahora.
        Instant sentAt = message.sentAt() != null ? message.sentAt() : trace.arrivedAt;
        if (!processedMessages.registerIfNew(trace.ref, sentAt)) {
            recordReceived(message, trace, true);
            return trace.end(Outcome.IGNORADO, Reason.DUPLICADO, new AttentionResult.Ignored("duplicado"));
        }
        Optional<Business> found = businesses.findByPhoneNumberId(message.phoneNumberId());
        if (found.isEmpty()) {
            log.warn("Mensaje para un número no registrado: {}", message.phoneNumberId());
            recordReceived(message, trace, false);
            return trace.end(Outcome.IGNORADO, Reason.NUMERO_NO_REGISTRADO, new AttentionResult.Ignored("número no registrado"));
        }
        Business base = found.get();
        ContactPseudonym basePseudonym = pseudonymizer.pseudonymOf(base.id(), message.contact());
        // En el número de la demo pública, el contacto puede estar atendiéndose como un negocio virtual «demo-…»: desde
        // aquí es ese negocio, con su seudónimo, en las cuotas, las pausas, los eventos y todo lo demás.
        DemoRoute route = demoRoute(base, basePseudonym, message);
        Business business = route.business();
        trace.business = business.id();
        trace.resolved = business;
        trace.contact = route.contact();
        // La voz, para este negocio (o esta demo), leída una sola vez: el mismo valor decide el mensaje_recibido de un
        // audio y si se transcribe (docs/voz/03-diseno.md, 3.14). Apagada, todo sigue exactamente el camino de siempre.
        boolean voiceOn = voice.enabled() && voiceSwitch.on(business.id());
        // Una nota de voz con la voz encendida: pasará por la etapa de voz si nada la calla antes.
        boolean voiceNote = voiceOn && voiceNotes != null && message.type() == MessageType.AUDIO;
        // Las reglas de traspaso se miran ya (son regex sobre el texto, sin IA): si es un tema de salud, ningún evento
        // de este mensaje lleva el seudónimo del contacto, tampoco el mensaje_recibido ni el whatsapp_envio (I10).
        Optional<HandoffReason> handoff = message.type() == MessageType.TEXT
                ? HandoffDetector.detect(message.text())
                : Optional.empty();
        trace.hideContact = handoff.filter(why -> why == HandoffReason.SALUD).isPresent();
        // De una nota de voz aún no se sabe si habla de salud: su mensaje_recibido va sin seudónimo, para que no se
        // pueda unir al contacto con ese traspaso por la referencia del mensaje (I10; docs/voz/03-diseno.md, 3.1).
        trace.anonymousReceived = voiceNote;
        recordReceived(message, trace, false);
        touch(business, trace, sentAt);
        // Si Meta ha dicho que el número ya no cuelga de la plataforma, ni se contesta ni se avisa: va antes que nada.
        // Es del número, o sea del negocio base, también para sus demos.
        if (numberDisconnected(base)) {
            return trace.end(Outcome.SILENCIADO, Reason.NUMERO_DESCONECTADO,
                    new AttentionResult.Silenced("número desconectado de la plataforma"));
        }
        // Lo que el negocio ha decidido desde su panel va antes que todo lo demás: ni ventana, ni cuotas, ni avisos.
        if (excludedByBusiness(business, trace)) {
            return trace.end(Outcome.SILENCIADO, Reason.EXCLUIDO, new AttentionResult.Silenced("contacto excluido por el negocio"));
        }
        if (businessQuiet(business)) {
            return trace.end(Outcome.SILENCIADO, Reason.CALLADO, new AttentionResult.Silenced("el negocio tiene callado al asistente"));
        }
        if (!withinReplyWindow(message)) {
            notifyHourly(business, new BusinessNotice.DelayedMessage(trace.contact));
            return message.sentAt() == null
                    ? trace.end(Outcome.TRASPASO, Reason.SIN_TIMESTAMP, new AttentionResult.Delegated("sin timestamp legible"))
                    : trace.end(Outcome.TRASPASO, Reason.FUERA_DE_VENTANA, new AttentionResult.Delegated("fuera de la ventana"));
        }
        LocalDate today = LocalDate.now(clock);
        YearMonth month = YearMonth.from(today);

        QuotaDecision decision = quotaPolicy.evaluate(business, trace.contact, today, month);
        if (decision == QuotaDecision.DO_NOT_REPLY) {
            if (usage.markOnce("abuse:%s:%s:%s".formatted(business.id().value(), trace.contact.value(), today))) {
                notifyContact(business, new BusinessNotice.ContactOverDailyLimit(trace.contact));
                telemetry.record(new QuotaCrossed(business.id(), trace.contact, QuotaKind.CONTACTO_DIARIO,
                        BigDecimal.valueOf(limits.maxMessagesPerContactPerDay() + 1L),
                        BigDecimal.valueOf(limits.maxMessagesPerContactPerDay()), QuotaUnit.MENSAJES));
            }
            return trace.end(Outcome.SILENCIADO, Reason.LIMITE_DIARIO, new AttentionResult.Silenced("límite diario del contacto"));
        }
        // Tras la cuota (el contador cuenta igual) y antes de cualquier envío, también el de la respuesta fija.
        Optional<Instant> pausedUntil = activePause(business, trace);
        if (pausedUntil.isPresent()) {
            return silencedByBusiness(business, trace, pausedUntil.get());
        }
        // El código de la demo no se trata como una pregunta: se le saluda, sin IA, ya vinculado a su demo.
        if (route.activated()) {
            return greetDemo(business, message, trace, today, month);
        }
        // La nota de voz se transcribe aquí: después de todo lo que calla al asistente (no se paga por lo que no se va
        // a contestar) y antes de todo lo que necesita el texto. Desde aquí sigue como un mensaje escrito.
        if (voiceNote) {
            trace.origin = Origin.AUDIO;
            // Con el presupuesto cortado no se transcribe: la respuesta fija del negocio, como hoy.
            if (decision == QuotaDecision.CANNED_BUDGET) {
                return budgetCut(business, message, trace, month);
            }
            if (decision == QuotaDecision.CANNED_DEMOS_TOTAL) {
                return demosBudgetCut(base, business, message, trace, month);
            }
            trace.valencianNote = wroteValencian(business, trace);
            VoiceNoteService.Outcome listened = voiceNotes.listen(business, trace.contact, message, trace.ref, route.demo(),
                    trace.valencianNote);
            // Lo que ha costado escucharla ya está sumado al mes, se conteste lo que se conteste.
            trace.voiceCostUsdMicros = listened.voiceCostUsdMicros();
            if (listened instanceof VoiceNoteService.Outcome.Rejected rejected) {
                return rejectVoiceNote(business, message, trace, today, month, rejected.rejection(), route.demo());
            }
            VoiceNoteService.Outcome.Heard heard = (VoiceNoteService.Outcome.Heard) listened;
            // Transcribir tarda segundos: si el negocio ha contestado mientras tanto, el asistente ya no dice nada.
            Optional<Instant> pausedAfterListening = activePause(business, trace);
            if (pausedAfterListening.isPresent()) {
                return silencedByBusiness(business, trace, pausedAfterListening.get());
            }
            noteDuration = heard.duration() == null ? Duration.ZERO : heard.duration();
            if (heard.text().isBlank()) {
                return unclearVoiceNote(business, message, trace, today, month, BigDecimal.ZERO, true, noteDuration,
                        route.demo());
            }
            message = message.transcribed(heard.text());
            handoff = HandoffDetector.detect(message.text());
            trace.hideContact = handoff.filter(why -> why == HandoffReason.SALUD).isPresent();
        }
        // Quien pide una persona, se queja, insulta o toca un tema de salud pasa al negocio aunque el presupuesto
        // esté cortado: no gasta IA (reglas antes de la IA, plan C4).
        if (handoff.isPresent()) {
            return handOff(business, message, trace, today, month, handoff.get(), route.demo());
        }
        // La cita no usa la IA: va antes del corte de presupuesto, que solo corta la IA.
        Optional<BookingService.Reply> booked;
        try {
            booked = bookingReply(business, message, trace);
        } catch (RuntimeException e) {
            return agendaDown(business, message, trace, month, BigDecimal.ZERO, e);
        }
        if (booked.isPresent() && booked.get().optOutByVoice()) {
            // «Baja» dicha en un audio: una transcripción no retira un permiso. Se le dice cómo hacerlo por escrito.
            send(business, message, trace, voiceTexts(business, trace, message).audioUnsubscribe(), month, BigDecimal.ZERO,
                    SendReason.FIJA_AUDIO_BAJA);
            return trace.end(Outcome.FIJA, Reason.AUDIO_BAJA, new AttentionResult.CannedReplied("baja dicha en un audio"));
        }
        if (booked.isPresent()) {
            return answerBooking(business, message, trace, month, booked.get(), BigDecimal.ZERO);
        }
        if (decision == QuotaDecision.CANNED_BUDGET) {
            return budgetCut(business, message, trace, month);
        }
        // El tope de las demos juntas en el número de la demo: lo mismo que el tope duro, con el aviso a Pablo del número.
        if (decision == QuotaDecision.CANNED_DEMOS_TOTAL) {
            return demosBudgetCut(base, business, message, trace, month);
        }
        trace.mode = decision == QuotaDecision.REPLY_SHORT ? ReplyMode.CORTO : ReplyMode.NORMAL;

        if (message.type() != MessageType.TEXT || message.text().isBlank()) {
            // Meta no pudo descargar lo que mandó el cliente (131052) y no es un audio: con la voz encendida se le
            // dice, en vez de «solo sé leer mensajes escritos» (docs/voz/03-diseno.md, 3.3).
            if (voiceOn && message.mediaFailed() && message.type() != MessageType.AUDIO) {
                send(business, message, trace, voiceTexts(business, trace, message).mediaFailed(), month, BigDecimal.ZERO,
                        SendReason.FIJA_MEDIO_FALLIDO);
                return trace.end(Outcome.FIJA, Reason.MEDIO_FALLIDO, new AttentionResult.CannedReplied("medio fallido"));
            }
            send(business, message, trace, english(business, trace, message) ? ENGLISH.unsupportedType()
                    : replySettings.unsupportedTypeReply(), month, BigDecimal.ZERO,
                    SendReason.FIJA_TIPO_NO_SOPORTADO);
            return trace.end(Outcome.FIJA, Reason.TIPO_NO_SOPORTADO,
                    new AttentionResult.CannedReplied("tipo no soportado: " + message.type()));
        }

        int maxTokens = decision == QuotaDecision.REPLY_SHORT
                ? replySettings.shortMaxOutputTokens()
                : replySettings.maxOutputTokens();
        List<LearnedAnswer> learned = learned(business);
        ReplyLanguage language = language(business, trace, message);
        // La nota de quien venía escribiendo en valenciano: en valenciano, salga como salga la transcripción.
        if (trace.valencianNote && message.fromAudio() && language != ReplyLanguage.EN) {
            language = ReplyLanguage.VA;
        }
        String instructions = ConversationPrompt.instructions(business.instructions(), learned, language,
                business.agendaSettings().isPresent());
        String prompt = ConversationPrompt.whatsApp(history(business, trace), message.text(), conversation,
                message.fromAudio());
        ChainOutcome outcome = chain.generate(new AiRequest(instructions, prompt, maxTokens), AI_DEADLINE);
        recordAttempts(business, trace, outcome, maxTokens);

        // La IA tarda segundos: si el negocio ha contestado mientras tanto, la respuesta ya no se manda.
        Optional<Instant> pausedAfterAi = activePause(business, trace);
        if (pausedAfterAi.isPresent()) {
            outcome.response().ifPresent(ai -> quotaPolicy.spend(business, month, 0, costs.aiCost(ai)));
            return silencedByBusiness(business, trace, pausedAfterAi.get());
        }

        if (outcome.response().isEmpty()) {
            send(business, message, trace, fallback(business, trace, message), month, BigDecimal.ZERO, SendReason.FIJA_IA_CAIDA);
            // La respuesta de espera promete que le escriben: queda en el panel, para que un negocio sin app pueda
            // (21/11/2026). Una demo por contacto no tiene panel.
            boolean inPanel = !trace.hideContact && controls != null && PanelQuestions.registerIfPanel(
                    controls.questions(), business, trace.contact, message.contact(), clock.instant());
            notifyHourly(business, new BusinessNotice.AiUnavailable(trace.contact, inPanel));
            return trace.end(Outcome.FIJA, Reason.IA_CAIDA, new AttentionResult.CannedReplied("todos los modelos han fallado"));
        }

        AiResponse ai = outcome.response().get();
        trace.link = outcome.answeringLink();
        trace.provider = ai.provider();
        BigDecimal aiCost = costs.aiCost(ai);
        // El validador: lo que rompa una regla se regenera una vez con la regla como aviso; a la segunda, la respuesta
        // prudente. La IA ya se ha gastado en los dos casos: su coste va con lo que se envíe.
        ReplyGuard.Allowed allowed = allowed(business, learned);
        Optional<ReplyGuard.Rule> broken = guard(trace, ai.text(), allowed);
        if (broken.isPresent()) {
            ChainOutcome retry = chain.generate(new AiRequest(instructions,
                    ConversationPrompt.regenerate(prompt, broken.get()), maxTokens), AI_DEADLINE);
            recordAttempts(business, trace, retry, maxTokens);
            if (retry.response().isEmpty()) {
                return consult(business, message, trace, today, month, aiCost, Reason.VALIDADOR, SendReason.FIJA_VALIDADOR,
                        route.demo());
            }
            ai = retry.response().get();
            aiCost = aiCost.add(costs.aiCost(ai));
            trace.link = retry.answeringLink();
            trace.provider = ai.provider();
            if (guard(trace, ai.text(), allowed).isPresent()) {
                return consult(business, message, trace, today, month, aiCost, Reason.VALIDADOR, SendReason.FIJA_VALIDADOR,
                        route.demo());
            }
        }
        if (ReplyGuard.unsure(ai.text()) && message.fromAudio()) {
            // Con una nota de voz, un «no sé» puede ser un audio a medias o mal transcrito: antes de callar al
            // asistente se le pide que lo escriba.
            return unclearVoiceNote(business, message, trace, today, month, aiCost, false, noteDuration, route.demo());
        }
        if (ReplyGuard.unsure(ai.text())) {
            return consult(business, message, trace, today, month, aiCost, Reason.NO_SABE, SendReason.FIJA_NO_SABE,
                    route.demo());
        }
        // Si la IA afirma una cita (solo la puede dar por hecha el código), sale el menú de la cita en su lugar.
        Optional<BookingService.Reply> guarded;
        try {
            guarded = guardBooking(business, message, trace, ai.text());
        } catch (RuntimeException e) {
            return agendaDown(business, message, trace, month, aiCost, e);
        }
        if (guarded.isPresent()) {
            return answerBooking(business, message, trace, month, guarded.get(), aiCost);
        }
        send(business, message, trace, withPreamble(business, message, trace, ai.text()), month, aiCost, SendReason.IA);
        remember(business, trace, message, ai.text());
        return trace.end(Outcome.RESPONDIDO, Reason.IA, new AttentionResult.Replied(ai.provider()));
    }

    /** El tope duro del presupuesto del negocio: su respuesta fija, sin IA ni transcripción, y los avisos del corte. */
    private AttentionResult budgetCut(Business business, IncomingMessage message, Trace trace, YearMonth month) {
        send(business, message, trace, fallback(business, trace, message), month, BigDecimal.ZERO, SendReason.FIJA_PRESUPUESTO);
        budgetNotices.cut(business, quotaPolicy.limitsFor(business), trace.contact, month, true,
                () -> quotaPolicy.monthCost(business, month));
        return trace.end(Outcome.FIJA, Reason.PRESUPUESTO_AGOTADO, new AttentionResult.CannedReplied("tope de presupuesto"));
    }

    /** El tope de las demos juntas en el número de la demo: como el tope duro, con el aviso a Pablo del número. */
    private AttentionResult demosBudgetCut(Business base, Business business, IncomingMessage message, Trace trace,
            YearMonth month) {
        send(business, message, trace, fallback(business, trace, message), month, BigDecimal.ZERO, SendReason.FIJA_PRESUPUESTO);
        budgetNotices.demosCut(base, month, quotaPolicy.demosTotalBudget(),
                () -> quotaPolicy.demosTotalCost(business, month));
        return trace.end(Outcome.FIJA, Reason.PRESUPUESTO_AGOTADO,
                new AttentionResult.CannedReplied("tope de presupuesto de las demos"));
    }

    /**
     * La nota de voz no se ha podido escuchar: el cliente recibe el texto fijo de ese motivo (docs/voz/03-diseno.md,
     * apartados 4 y 5), que cuenta como una respuesta más, y el asistente sigue atendiéndole.
     */
    private AttentionResult rejectVoiceNote(Business business, IncomingMessage message, Trace trace, LocalDate today,
            YearMonth month, VoiceNoteService.Rejection rejection, boolean demo) {
        VoiceSettings.Texts texts = voiceTexts(business, trace, message);
        return switch (rejection) {
            case NO_ADMITIDO -> {
                send(business, message, trace, texts.audioUnavailable(), month, BigDecimal.ZERO, SendReason.FIJA_AUDIO_NO_ADMITIDO);
                yield trace.end(Outcome.FIJA, Reason.AUDIO_NO_ADMITIDO, new AttentionResult.CannedReplied("audio no admitido"));
            }
            case LARGO -> {
                send(business, message, trace, demo ? texts.audioTooLongDemo() : texts.audioTooLong(), month, BigDecimal.ZERO,
                        SendReason.FIJA_AUDIO_LARGO);
                yield trace.end(Outcome.FIJA, Reason.AUDIO_LARGO, new AttentionResult.CannedReplied("audio largo"));
            }
            case TOPE_CONTACTO -> {
                voiceLimitNotice(business, trace, today, demo);
                send(business, message, trace, texts.audioCap(), month, BigDecimal.ZERO, SendReason.FIJA_AUDIO_TOPE);
                yield trace.end(Outcome.FIJA, Reason.AUDIO_TOPE, new AttentionResult.CannedReplied("tope de audio del contacto"));
            }
            case TOPE_DEMO -> {
                send(business, message, trace, texts.audioCap(), month, BigDecimal.ZERO, SendReason.FIJA_AUDIO_TOPE);
                yield trace.end(Outcome.FIJA, Reason.AUDIO_TOPE, new AttentionResult.CannedReplied("tope de notas de la demo"));
            }
            case TOPE_MES -> {
                // El aviso al negocio y a Pablo salió cuando se cruzó el tope (BudgetNotices.afterVoiceSpend).
                send(business, message, trace, texts.audioUnavailable(), month, BigDecimal.ZERO, SendReason.FIJA_AUDIO_TOPE);
                yield trace.end(Outcome.FIJA, Reason.AUDIO_TOPE, new AttentionResult.CannedReplied("tope de voz del mes"));
            }
            case SIN_RESERVA -> {
                send(business, message, trace, texts.audioUnavailable(), month, BigDecimal.ZERO, SendReason.FIJA_AUDIO_FALLIDO);
                yield trace.end(Outcome.FIJA, Reason.AUDIO_FALLIDO, new AttentionResult.CannedReplied("sin reserva de audio"));
            }
            case FALLIDO -> {
                send(business, message, trace, texts.audioFailed(), month, BigDecimal.ZERO, SendReason.FIJA_AUDIO_FALLIDO);
                yield trace.end(Outcome.FIJA, Reason.AUDIO_FALLIDO, new AttentionResult.CannedReplied("audio fallido"));
            }
        };
    }

    /**
     * El contacto ha pasado su tope de audio del día: el evento y, si hay negocio detrás (no en una demo), su aviso, una
     * vez al día por contacto. Es un refuerzo: si falla, el cliente recibe su respuesta igual.
     */
    private void voiceLimitNotice(Business business, Trace trace, LocalDate today, boolean demo) {
        try {
            if (!usage.markOnce("voz-tope:%s:%s:%s".formatted(business.id().value(), trace.contact.value(), today))) {
                return;
            }
            int cap = voice.limits().contactSecondsPerDay();
            telemetry.record(new QuotaCrossed(business.id(), trace.contact, QuotaKind.AUDIO_CONTACTO_DIARIO,
                    BigDecimal.valueOf((long) cap + voice.limits().reservationSeconds()), BigDecimal.valueOf(cap),
                    QuotaUnit.SEGUNDOS));
            if (!demo) {
                notifyContact(business, new BusinessNotice.ContactOverVoiceLimit(trace.contact));
            }
        } catch (RuntimeException e) {
            log.warn("No se pudo avisar del tope de audio de un contacto: {}", SafeErrors.describe(e));
        }
    }

    /**
     * A qué negocio se atiende al contacto, con su seudónimo en él; demo: es un negocio virtual «demo-…» (una demo por
     * contacto); activated: acaba de mandar el código de su demo.
     */
    private record DemoRoute(Business business, ContactPseudonym contact, boolean demo, boolean activated) {
    }

    /**
     * La demo por contacto (docs/demo-por-contacto.md), solo en el número del negocio base. Un mensaje que es solo un
     * código «DEMO-&lt;id&gt;» de un perfil que existe vincula al contacto con él y se le atiende como el negocio virtual
     * «demo-&lt;id&gt;»; un código desconocido no cambia nada. Sin código, si el contacto tiene un vínculo vigente con un perfil
     * que existe, se le atiende como ese negocio; si no, como el base. Es un refuerzo: si Firestore falla al resolverlo
     * se atiende como el base (con un aviso en el log sin datos), igual que con los controles del panel. basePseudonym:
     * el seudónimo del contacto en el negocio base, que es con el que se guarda el vínculo.
     */
    private DemoRoute demoRoute(Business base, ContactPseudonym basePseudonym, IncomingMessage message) {
        DemoRoute asBase = new DemoRoute(base, basePseudonym, false, false);
        if (demos == null || !demos.appliesTo(base)) {
            return asBase;
        }
        try {
            Instant now = clock.instant();
            Optional<String> code = message.type() == MessageType.TEXT ? demos.codeIn(message.text()) : Optional.empty();
            if (code.isPresent()) {
                Optional<Business> demo = demos.profile(base, code.get());
                if (demo.isPresent()) {
                    demos.link(base, basePseudonym, code.get(), now);
                    return new DemoRoute(demo.get(), pseudonymizer.pseudonymOf(demo.get().id(), message.contact()), true, true);
                }
            }
            Optional<Business> linked = demos.linked(base, basePseudonym, now);
            if (linked.isPresent()) {
                return new DemoRoute(linked.get(), pseudonymizer.pseudonymOf(linked.get().id(), message.contact()), true, false);
            }
        } catch (RuntimeException e) {
            log.warn("No se pudo resolver la demo del contacto: {}", SafeErrors.describe(e));
        }
        return asBase;
    }

    /**
     * El saludo de la demo: el aviso de IA (si es lo primero que recibe ese contacto de esa demo) y el saludo fijo, que
     * no gasta IA. Es una respuesta fija más: cuenta como respuesta del negocio virtual y emite su whatsapp_envio con
     * motivo fija_demo y su atencion con motivo demo_saludo. Antes del envío, a Pablo le llega el aviso de que alguien
     * ha abierto esa demo (una vez por contacto y día; sin teléfono): es el momento de hacer el seguimiento al negocio.
     */
    private AttentionResult greetDemo(Business business, IncomingMessage message, Trace trace, LocalDate today,
            YearMonth month) {
        if (usage.markOnce("demo-abierta:%s:%s:%s".formatted(business.id().value(), trace.contact.value(), today))) {
            operatorNotifier.notify(OperatorNotice.demoOpened(business, "Alguien ha abierto la demo de " + business.name()
                    + " con su enlace. Si el enlace solo lo tiene el negocio, la está probando ahora: buen momento para"
                    + " escribirle. Un aviso por contacto y día."));
        }
        String greeting = english(business, trace, message) ? ENGLISH.demoGreeting() : demos.greeting(business);
        send(business, message, trace, aiNotice(business, message, trace) + greeting, month, BigDecimal.ZERO,
                SendReason.FIJA_DEMO);
        return trace.end(Outcome.FIJA, Reason.DEMO_SALUDO, new AttentionResult.CannedReplied("saludo de la demo"));
    }

    /**
     * Lo que la ficha del negocio permite decir: sus importes (y los precios de la agenda), sus sitios y sus
     * teléfonos, también los de las respuestas aprendidas desde el panel (son ficha del negocio).
     */
    private static ReplyGuard.Allowed allowed(Business business, List<LearnedAnswer> learned) {
        List<BigDecimal> prices = business.agendaSettings()
                .map(agenda -> agenda.services().stream().map(BookableService::priceEur).toList())
                .orElse(List.of());
        return ReplyGuard.allowedFrom(business.instructions() + ConversationPrompt.learnedSection(learned), prices);
    }

    /** Las respuestas aprendidas del negocio; sin panel o si fallan, ninguna. */
    private List<LearnedAnswer> learned(Business business) {
        return controls == null ? List.of() : controls.learned().listOrEmpty(business.id());
    }

    /**
     * Si el número del negocio está desconectado de la plataforma (account_update de Meta, coexistencia). Si no se puede
     * saber, se atiende: es un refuerzo, no un punto de fallo (el mismo criterio que el asistente callado).
     */
    private boolean numberDisconnected(Business business) {
        if (controls == null) {
            return false;
        }
        try {
            return controls.disconnections().find(business.id()).isPresent();
        } catch (RuntimeException e) {
            log.warn("No se pudo saber si el número del negocio está desconectado: {}", SafeErrors.describe(e));
            return false;
        }
    }

    /** Si el negocio ha excluido a ese contacto desde su panel. Si no se puede saber, se atiende: no tumba nada. */
    private boolean excludedByBusiness(Business business, Trace trace) {
        if (controls == null) {
            return false;
        }
        try {
            return controls.excluded().isExcluded(business.id(), trace.contact);
        } catch (RuntimeException e) {
            log.warn("No se pudo saber si el contacto está excluido: {}", SafeErrors.describe(e));
            return false;
        }
    }

    /** Si el negocio tiene callado al asistente desde su panel («callado hasta…», «de vacaciones»). */
    private boolean businessQuiet(Business business) {
        if (controls == null) {
            return false;
        }
        try {
            Instant now = clock.instant();
            return controls.pauses().pausedUntil(business.id()).filter(until -> until.isAfter(now)).isPresent();
        } catch (RuntimeException e) {
            log.warn("No se pudo saber si el negocio tiene callado al asistente: {}", SafeErrors.describe(e));
            return false;
        }
    }

    /**
     * La consulta pendiente para el panel del negocio, con el teléfono del cliente (cifrado en Firestore) para
     * poder contestarle desde allí. Es un refuerzo del aviso por correo: si falla, la atención sigue.
     */
    private void registerQuestion(Business business, IncomingMessage message, Trace trace) {
        if (controls != null && PanelQuestions.register(controls.questions(), business, trace.contact, message.contact(),
                clock.instant())) {
            trace.questionRegistered = true;
        }
    }

    /**
     * La demo pública: el negocio base de la demo (Barbería Norte), sin perfil de demo por contacto. Quien la prueba es
     * un negocio interesado, así que no se calla con él y se le contesta el texto de demo; pero el aviso y la consulta
     * en el panel siguen saliendo, para que Pablo, que tiene su correo, pueda probarlos (decidido por Pablo el
     * 21/11/2026).
     */
    private boolean publicDemo(Business business) {
        return demos != null && demos.appliesTo(business);
    }

    /** La regla que rompe la respuesta, apuntada en la traza; [NO_SE] no se valida: es la IA diciendo que no sabe. */
    private static Optional<ReplyGuard.Rule> guard(Trace trace, String reply, ReplyGuard.Allowed allowed) {
        if (ReplyGuard.unsure(reply)) {
            return Optional.empty();
        }
        Optional<ReplyGuard.Rule> broken = ReplyGuard.check(reply, allowed);
        broken.ifPresent(rule -> {
            trace.guardBlocks++;
            trace.guardRule = GuardRule.valueOf(rule.name());
        });
        return broken;
    }

    /**
     * La IA no lo sabe ([NO_SE]) o el validador ha parado dos respuestas: se contesta la respuesta prudente, el
     * asistente se calla con el cliente lo mismo que con PERSONA, y al negocio le llega el aviso de consulta pendiente
     * (uno por contacto y día). La pausa y el aviso van antes del envío, como en el traspaso a persona. En una demo
     * (demo) no hay negocio detrás: ni pausa, ni aviso, ni consulta pendiente; sale el texto de la demo, que cuenta qué
     * haría el asistente de verdad, y el contacto sigue atendido (resultado fija, con el mismo motivo). En la demo
     * pública (publicDemo) sale ese mismo texto y no hay pausa, pero sí el aviso y la consulta pendiente.
     */
    private AttentionResult consult(Business business, IncomingMessage message, Trace trace, LocalDate today,
            YearMonth month, BigDecimal aiCost, Reason reason, SendReason sendReason, boolean demo) {
        boolean showcase = !demo && publicDemo(business);
        if (!demo) {
            if (!showcase) {
                pauses.extendPause(business.id(), trace.contact, clock.instant().plus(silence(business)));
            }
            if (usage.markOnce("consulta:%s:%s:%s".formatted(business.id().value(), trace.contact.value(), today))) {
                notifyContact(business, new BusinessNotice.QuestionPending(trace.contact, excerptOf(message),
                        linkOnly(message)));
            }
            registerQuestion(business, message, trace);
        }
        boolean english = english(business, trace, message);
        String template = demo || showcase
                ? (english ? ENGLISH.demoUnknown() : demos.unknownReply())
                : (english ? ENGLISH.unknown() : replySettings.unknownReply());
        String reply = template.replace("{negocio}", business.name());
        send(business, message, trace, withPreamble(business, message, trace, reply), month, aiCost, sendReason);
        remember(business, trace, message, reply);
        String what = reason == Reason.NO_SABE ? "la IA no lo sabe" : "el validador ha parado la respuesta";
        return demo || showcase
                ? trace.end(Outcome.FIJA, reason, new AttentionResult.CannedReplied("demo: " + what))
                : trace.end(Outcome.TRASPASO, reason, new AttentionResult.Delegated(what));
    }

    /**
     * Una nota de voz que no se entiende: la transcripción sale vacía (empty) o la IA contesta que no sabe
     * (docs/voz/03-diseno.md, 3.8). La primera vez se le pide que lo escriba, sin pausa ni aviso al negocio, y se apunta
     * la hora de esa pregunta para el contacto. Solo cuenta como segunda una nota mandada al menos REASK_GRACE después
     * de la pregunta, antes de REASK_WINDOW y que se empezó a grabar después de la pregunta (noteDuration: lo que dura;
     * una nota de 45 s mandada 40 s después ya se estaba grabando cuando llegó, visto en la revisión del 12/11/2026):
     * sigue el camino de hoy (vacía, el traspaso a PERSONA; «no sé», la respuesta prudente con su pausa). Cualquier otra
     * (otro trozo de la misma ráfaga) se queda sin respuesta; lo que dijo se guarda en la memoria, que ya ha pasado las
     * reglas de salud, para cuando el cliente escriba.
     *
     * <p>La marca se crea antes de enviar, en una operación atómica: con dos trozos a la vez, solo uno pregunta. Si el
     * envío falla, se borra. Si el almacén no responde, se pregunta igual: mejor repetir la pregunta que callar.
     */
    private AttentionResult unclearVoiceNote(Business business, IncomingMessage message, Trace trace, LocalDate today,
            YearMonth month, BigDecimal aiCost, boolean empty, Duration noteDuration, boolean demo) {
        String key = "repregunta:%s:%s".formatted(business.id().value(), trace.contact.value());
        Instant now = clock.instant();
        Optional<Instant> asked;
        try {
            asked = usage.stampOnce(key, now, now.minus(REASK_WINDOW));
        } catch (RuntimeException e) {
            log.warn("No se pudo apuntar la repregunta de una nota de voz: {}", SafeErrors.describe(e));
            asked = Optional.empty();
        }
        if (asked.isEmpty()) {
            String question = voiceTexts(business, trace, message).audioUnclear();
            try {
                // Con el aviso de IA si es lo primero que recibe ese contacto, como cualquier primera respuesta (I14).
                send(business, message, trace, aiNotice(business, message, trace) + question, month, aiCost,
                        empty ? SendReason.FIJA_AUDIO_VACIO : SendReason.FIJA_AUDIO_NO_SABE);
            } catch (RuntimeException e) {
                // También si el almacén falló al apuntarla: pudo llegar a escribirla.
                forgetReask(key);
                throw e;
            }
            if (!empty) {
                remember(business, trace, message, question);
            }
            return empty
                    ? trace.end(Outcome.FIJA, Reason.AUDIO_VACIO, new AttentionResult.CannedReplied("audio sin texto"))
                    : trace.end(Outcome.FIJA, Reason.AUDIO_NO_SABE, new AttentionResult.CannedReplied("la IA no sabe, con un audio"));
        }
        Instant sentAt = message.sentAt() != null ? message.sentAt() : trace.arrivedAt;
        boolean second = !sentAt.isBefore(asked.get().plus(REASK_GRACE)) && !sentAt.minus(noteDuration).isBefore(asked.get());
        if (!second) {
            // La IA ya se ha gastado aunque no se conteste nada.
            if (aiCost.signum() > 0) {
                quotaPolicy.spend(business, month, 0, aiCost);
            }
            if (!empty) {
                remember(business, trace, message, null);
            }
            return trace.end(Outcome.SILENCIADO, Reason.AUDIO_REPETIDO,
                    new AttentionResult.Silenced("otro trozo de una ráfaga que no se entiende"));
        }
        return empty
                ? handOff(business, message, trace, today, month, HandoffReason.PERSONA, demo)
                : consult(business, message, trace, today, month, aiCost, Reason.NO_SABE, SendReason.FIJA_NO_SABE, demo);
    }

    /**
     * Borra la marca de una repregunta que no llegó a salir. Si falla, la marca se queda: el siguiente audio que no se
     * entienda en esos 10 minutos seguiría el camino de la segunda vez sin que el cliente haya visto la pregunta. Hace
     * falta que fallen a la vez el envío y el almacén.
     */
    private void forgetReask(String key) {
        try {
            usage.unmark(key);
        } catch (RuntimeException e) {
            log.warn("No se pudo borrar la marca de una repregunta: {}", SafeErrors.describe(e));
        }
    }

    /** Los turnos de las últimas 24 h con ese contacto. Si la memoria falla, se contesta sin ella. */
    private List<ConversationTurn> history(Business business, Trace trace) {
        if (trace.turns == null) {
            trace.turns = readHistory(business, trace);
        }
        return trace.turns;
    }

    private List<ConversationTurn> readHistory(Business business, Trace trace) {
        if (!conversation.enabled()) {
            return List.of();
        }
        try {
            return conversations.recent(business.id(), trace.contact, clock.instant().minus(conversation.retention()));
        } catch (RuntimeException e) {
            log.warn("No se pudo leer la memoria del contacto: {}", SafeErrors.describe(e));
            return List.of();
        }
    }

    /**
     * El idioma en que se le contesta a ese cliente: el del mensaje, si sus palabras lo dicen (ReplyLanguage); si no
     * («ok», una foto, un audio que no se pudo escuchar), el de lo último que escribió en las 24 h de memoria; y si
     * tampoco, español. La memoria se lee una vez por mensaje, y solo cuando hace falta: con un mensaje en castellano
     * no se toca.
     */
    private ReplyLanguage language(Business business, Trace trace, IncomingMessage message) {
        Optional<ReplyLanguage> said = ReplyLanguage.detect(message.text());
        if (said.isPresent()) {
            return said.get();
        }
        if (trace.spokenBefore == null) {
            trace.spokenBefore = spokenBefore(business, trace);
        }
        return trace.spokenBefore;
    }

    private ReplyLanguage spokenBefore(Business business, Trace trace) {
        List<ConversationTurn> turns = history(business, trace);
        for (int i = turns.size() - 1; i >= 0; i--) {
            ConversationTurn turn = turns.get(i);
            if (turn.speaker() == ConversationTurn.Speaker.CLIENTE) {
                Optional<ReplyLanguage> said = ReplyLanguage.detect(turn.text());
                if (said.isPresent()) {
                    return said.get();
                }
            }
        }
        return ReplyLanguage.ES;
    }

    /**
     * Si lo último que escribió o dijo el contacto en las 24 h de memoria estaba en valenciano: decide con qué pareja
     * de idiomas se escucha su nota de voz. Sin nada antes, o si lo último fue castellano o inglés, no.
     */
    private boolean wroteValencian(Business business, Trace trace) {
        List<ConversationTurn> turns = history(business, trace);
        for (int i = turns.size() - 1; i >= 0; i--) {
            ConversationTurn turn = turns.get(i);
            if (turn.speaker() != ConversationTurn.Speaker.CLIENTE) {
                continue;
            }
            if (ReplyLanguage.valencian(turn.text())) {
                return true;
            }
            if (ReplyLanguage.detect(turn.text()).isPresent()) {
                return false;
            }
        }
        return false;
    }

    private boolean english(Business business, Trace trace, IncomingMessage message) {
        return language(business, trace, message) == ReplyLanguage.EN;
    }

    /** Los textos fijos de la voz en el idioma del cliente. */
    private VoiceSettings.Texts voiceTexts(Business business, Trace trace, IncomingMessage message) {
        return english(business, trace, message) ? VOICE_ENGLISH : voice.texts();
    }

    /**
     * La respuesta fija cuando la IA no contesta o el presupuesto está cortado: la de la ficha del negocio; en inglés,
     * la de EnglishTexts, que es una para todos porque las fichas no la traen.
     */
    private String fallback(Business business, Trace trace, IncomingMessage message) {
        return english(business, trace, message)
                ? ENGLISH.fallback().replace("{negocio}", business.name())
                : business.fallbackReply();
    }

    /**
     * Guarda el mensaje y la respuesta, con caducidad. El envío ya está hecho: si falla, no se tumba. reply es null
     * cuando el mensaje se queda sin respuesta (un trozo de una ráfaga de audios): se guarda solo lo que dijo el cliente.
     */
    private void remember(Business business, Trace trace, IncomingMessage message, String reply) {
        if (!conversation.enabled()) {
            return;
        }
        Instant now = clock.instant();
        ConversationTurn said = new ConversationTurn(ConversationTurn.Speaker.CLIENTE, message.text(), now, message.fromAudio());
        try {
            conversations.append(business.id(), trace.contact,
                    reply == null ? List.of(said) : List.of(said, new ConversationTurn(ConversationTurn.Speaker.ASISTENTE, reply, now)),
                    conversation.maxTurns(), now.minus(conversation.retention()), now.plus(conversation.retention()));
        } catch (RuntimeException e) {
            log.warn("No se pudo guardar la memoria del contacto: {}", SafeErrors.describe(e));
        }
    }

    /**
     * La agenda no responde (Firestore o, mañana, Booksy): al cliente, la respuesta fija para que lo intente luego
     * o pida PERSONA; al negocio y a Pablo, un aviso por hora. El mensaje queda registrado, así que Meta no lo
     * reintenta: por eso se contesta algo en vez de fallar.
     */
    private AttentionResult agendaDown(Business business, IncomingMessage message, Trace trace, YearMonth month,
            BigDecimal aiCost, RuntimeException e) {
        log.warn("La agenda no responde para el mensaje {}: {}", trace.ref, SafeErrors.describe(e));
        notifyHourly(business, new BusinessNotice.AgendaUnavailable(trace.contact));
        LocalDateTime hour = LocalDateTime.now(clock).truncatedTo(ChronoUnit.HOURS);
        if (usage.markOnce("notice-pablo:%s:agenda_caida:%s".formatted(business.id().value(), hour))) {
            operatorNotifier.notify(OperatorNotice.agendaDown(business,
                    "La agenda de " + business.name() + " no responde: " + SafeErrors.describe(e)));
        }
        String reply = (english(business, trace, message) ? ENGLISH.agendaDown() : replySettings.agendaDownReply())
                .replace("{negocio}", business.name());
        send(business, message, trace, withPreamble(business, message, trace, reply), month, aiCost,
                SendReason.FIJA_AGENDA_CAIDA);
        return trace.end(Outcome.FIJA, Reason.AGENDA_CAIDA, new AttentionResult.CannedReplied("la agenda no responde"));
    }

    /** Lo que contesta la cita, si el negocio tiene agenda y el mensaje es de cita. */
    private Optional<BookingService.Reply> bookingReply(Business business, IncomingMessage message, Trace trace) {
        if (booking == null || business.agendaSettings().isEmpty()) {
            return Optional.empty();
        }
        AgendaCustomer customer = new AgendaCustomer(trace.contact, message.contact());
        if (message.type() == MessageType.INTERACTIVE && message.choice() != null) {
            return booking.onChoice(business, customer, message.choice(), trace.ref);
        }
        if (message.type() == MessageType.TEXT && !message.text().isBlank()) {
            return booking.onText(business, customer, message.text(), message.sentAt(), trace.ref, message.fromAudio());
        }
        return Optional.empty();
    }

    private Optional<BookingService.Reply> guardBooking(Business business, IncomingMessage message, Trace trace,
            String aiText) {
        if (booking == null || business.agendaSettings().isEmpty()) {
            return Optional.empty();
        }
        return booking.onAiReply(business, new AgendaCustomer(trace.contact, message.contact()), aiText, trace.ref);
    }

    /**
     * La hora del último mensaje del contacto, para saber si la ventana de 24 h está abierta antes de mandarle un
     * recordatorio (docs/recordatorios.md). Si falla, la atención sigue: el recordatorio irá con plantilla.
     */
    private void touch(Business business, Trace trace, Instant sentAt) {
        try {
            activity.touch(business.id(), trace.contact, sentAt);
        } catch (RuntimeException e) {
            log.warn("No se pudo apuntar la hora del mensaje de un contacto: {}", SafeErrors.describe(e));
        }
    }

    /**
     * Envía lo que dice la cita, con el aviso de IA si es lo primero que recibe ese contacto y, tras él, el saludo
     * corto si el cliente saludó al escribir (Greeting): «Hola, ¿tenéis hueco mañana a las 18:00?» recibe «¡Hola!» y
     * después la tarjeta. Una pulsación de botón no saluda; si el cliente no saluda, no se añade nada.
     */
    private AttentionResult answerBooking(Business business, IncomingMessage message, Trace trace, YearMonth month,
            BookingService.Reply reply, BigDecimal aiCost) {
        if (reply.message() == null) {
            // Pulsación repetida: el efecto y su mensaje ya los dio la primera.
            if (aiCost.signum() > 0) {
                quotaPolicy.spend(business, month, 0, aiCost);
            }
            return trace.end(Outcome.IGNORADO, Reason.CITA, new AttentionResult.Ignored("pulsación repetida"));
        }
        send(business, message, trace, reply.message().withPrefix(aiNotice(business, message, trace) + greetingFor(message)), month,
                aiCost, SendReason.CITA);
        return trace.end(Outcome.RESPONDIDO, Reason.CITA, new AttentionResult.BookingReplied());
    }

    /** El saludo corto con su salto de línea si el cliente ha saludado en un texto; si no, nada. */
    private static String greetingFor(IncomingMessage message) {
        return message.type() == MessageType.TEXT
                ? Greeting.replyTo(message.text()).map(greeting -> greeting + "\n\n").orElse("")
                : "";
    }

    /**
     * El mensaje pasa al negocio (PERSONA o una frase que pide una persona, una queja, malas formas o un tema de
     * salud): se le contesta el texto fijo de ese motivo, con antes de qué hora le escribe una persona si la ficha
     * tiene horario; el asistente se calla con él lo mismo que cuando el negocio le contesta a mano; y al negocio le
     * llega el aviso con el motivo (uno por contacto y día). La pausa y el aviso van antes del envío: si Meta falla,
     * el negocio se entera igual y la IA no vuelve a contestarle. En salud, ni el aviso ni el evento atencion llevan
     * el seudónimo (I10), y el envío va con el motivo genérico fija_traspaso. En una demo (demo) no hay negocio detrás:
     * ni pausa ni aviso; sale el texto de la demo de ese motivo, que cuenta qué haría el asistente de verdad, y el
     * contacto sigue atendido (resultado fija, con el mismo motivo; en salud, igual sin seudónimo). En la demo pública
     * (publicDemo) sale ese mismo texto y no hay pausa, pero sí el aviso y la consulta pendiente. Un tema de salud en un
     * negocio sin app (healthNoApp) no tiene dónde contestarse: ni el panel, porque no se guarda (I10), ni su WhatsApp;
     * así que no hay pausa y se le dice al cliente que lo hable con el negocio en persona o por teléfono (decidido por
     * Pablo el 21/11/2026).
     */
    private AttentionResult handOff(Business business, IncomingMessage message, Trace trace, LocalDate today,
            YearMonth month, HandoffReason why, boolean demo) {
        String reply;
        boolean english = english(business, trace, message);
        boolean showcase = !demo && publicDemo(business);
        boolean healthNoApp = !demo && !showcase && why == HandoffReason.SALUD && !business.whatsappApp();
        String demoReply = (english ? ENGLISH.demoHandoff(why) : demo || showcase ? demos.handoffReply(why) : "")
                .replace("{negocio}", business.name());
        if (demo) {
            reply = aiNotice(business, message, trace) + demoReply;
        } else {
            if (!showcase && !healthNoApp) {
                pauses.extendPause(business.id(), trace.contact, clock.instant().plus(silence(business)));
            }
            if (usage.markOnce("handoff:%s:%s:%s".formatted(business.id().value(), trace.contact.value(), today))) {
                notifyContact(business, new BusinessNotice.HandoffRequested(trace.contact, why,
                        why == HandoffReason.SALUD ? null : excerptOf(message)));
            }
            // En el panel queda también como consulta pendiente, por si el correo no llega (revisión del 29/10/2026):
            // el negocio la ve ahí y puede contestar desde el panel. En salud no: no se guarda nada de ese mensaje.
            if (why != HandoffReason.SALUD) {
                registerQuestion(business, message, trace);
            }
            if (showcase) {
                reply = aiNotice(business, message, trace) + demoReply;
            } else if (healthNoApp) {
                reply = aiNotice(business, message, trace)
                        + (english ? ENGLISH.handoffHealthNoApp() : replySettings.handoffReplyHealthNoApp())
                                .replace("{negocio}", business.name());
            } else {
                ZonedDateTime now = ZonedDateTime.now(clock);
                reply = aiNotice(business, message, trace) + (english
                        ? HandoffReplies.replyEn(ENGLISH, business, why, now)
                        : HandoffReplies.reply(replySettings, business, why, now));
            }
        }
        send(business, message, trace, reply, month, BigDecimal.ZERO,
                why == HandoffReason.PERSONA ? SendReason.FIJA_PERSONA : SendReason.FIJA_TRASPASO);
        String what = switch (why) {
            case PERSONA -> "el cliente pide una persona";
            case QUEJA -> "una queja";
            case INSULTO -> "malas formas";
            case SALUD -> "un tema de salud";
        };
        Reason reason = switch (why) {
            case PERSONA -> Reason.PERSONA;
            case QUEJA -> Reason.QUEJA;
            case INSULTO -> Reason.INSULTO;
            case SALUD -> Reason.SALUD;
        };
        return demo || showcase
                ? trace.end(Outcome.FIJA, reason, new AttentionResult.CannedReplied("demo: " + what))
                : trace.end(Outcome.TRASPASO, reason, new AttentionResult.Delegated(what));
    }

    /**
     * Lo que dijo el cliente en su nota de voz, recortado, para el correo al negocio; null si el mensaje no vino de un
     * audio (los avisos de lo escrito siguen sin llevar texto) o no hay nada que enseñar.
     */
    private static Excerpt excerptOf(IncomingMessage message) {
        return message.fromAudio() ? Excerpt.of(message.text()).orElse(null) : null;
    }

    /**
     * Si lo que escribió el cliente es solo un enlace (un reel, una web), para que el aviso lo diga. Lo dictado en una
     * nota de voz no cuenta: ahí nadie comparte un enlace.
     */
    private static boolean linkOnly(IncomingMessage message) {
        return message.type() == MessageType.TEXT && !message.fromAudio() && SharedLink.isAll(message.text());
    }

    /** Cuánto se calla el asistente con un contacto cuando le toca al negocio: lo mismo que tras un eco suyo. */
    private static Duration silence(Business business) {
        return business.silenceAfterBusinessReply().isZero()
                ? Business.DEFAULT_SILENCE
                : business.silenceAfterBusinessReply();
    }

    private Optional<Instant> activePause(Business business, Trace trace) {
        Instant now = clock.instant();
        return pauses.pausedUntil(business.id(), trace.contact).filter(until -> until.isAfter(now));
    }

    private AttentionResult silencedByBusiness(Business business, Trace trace, Instant until) {
        telemetry.record(new BusinessPause(business.id(), trace.contact, trace.ref, PauseKind.MENSAJE_SILENCIADO, until));
        return trace.end(Outcome.SILENCIADO, Reason.PAUSA_NEGOCIO,
                new AttentionResult.Silenced("el negocio contesta a mano"));
    }

    /**
     * Delante de la respuesta de la IA: el aviso de IA mientras a ese contacto
     * no le haya llegado ninguno (I14; la marca dura lo que las de uso, 400 días)
     * y la disculpa si el mensaje lleva esperando.
     */
    private String withPreamble(Business business, IncomingMessage message, Trace trace, String reply) {
        StringBuilder text = new StringBuilder(aiNotice(business, message, trace));
        if (replySettings.delayApology() != null && message.sentAt() != null
                && Duration.between(message.sentAt(), clock.instant()).compareTo(replySettings.delayApologyAfter()) >= 0) {
            text.append(english(business, trace, message) ? ENGLISH.delayApology() : replySettings.delayApology())
                    .append("\n\n");
        }
        return text.append(reply).toString();
    }

    /**
     * El aviso de IA con su salto mientras a ese contacto no le haya llegado ninguno; si no, vacío. Se marca
     * como dado cuando Meta acepta el envío (send): si el envío falla, va en la siguiente respuesta (I14; visto
     * en staging el 23/10/2026 con un token anulado). Dos respuestas a la vez podrían llevarlo las dos: se
     * prefiere a que falte.
     */
    private String aiNotice(Business business, IncomingMessage message, Trace trace) {
        String key = "ai-notice:%s:%s".formatted(business.id().value(), trace.contact.value());
        if (replySettings.aiNotice() != null && !usage.isMarked(key)) {
            trace.aiNoticeKey = key;
            String notice = english(business, trace, message) ? ENGLISH.aiNotice() : replySettings.aiNotice();
            return notice.replace("{negocio}", business.name()) + "\n\n";
        }
        return "";
    }

    /** Tras un envío aceptado: el aviso de IA que llevaba queda dado. El envío ya está hecho: si falla, no se tumba. */
    private void markAiNoticeGiven(Trace trace) {
        if (trace.aiNoticeKey == null) {
            return;
        }
        trace.aiNotice = true;
        try {
            usage.markOnce(trace.aiNoticeKey);
        } catch (RuntimeException e) {
            log.warn("No se pudo marcar el aviso de IA como dado: {}", SafeErrors.describe(e));
        }
    }

    private void recordReceived(IncomingMessage message, Trace trace, boolean duplicate) {
        Long delayMs = message.sentAt() == null ? null
                : Math.clamp(Duration.between(message.sentAt(), trace.arrivedAt).toMillis(),
                        MIN_WEBHOOK_DELAY_MS, MAX_WEBHOOK_DELAY_MS);
        telemetry.record(new MessageReceived(trace.business,
                trace.hideContact || trace.anonymousReceived ? null : trace.contact, trace.ref,
                kindOf(message.type()), message.text().length(), message.sentAt(), delayMs, duplicate));
    }

    private static MessageKind kindOf(MessageType type) {
        return switch (type) {
            case TEXT -> MessageKind.TEXTO;
            case AUDIO -> MessageKind.AUDIO;
            case INTERACTIVE -> MessageKind.INTERACTIVO;
            case UNSUPPORTED -> MessageKind.OTRO;
        };
    }

    private void recordAttempts(Business business, Trace trace, ChainOutcome outcome, int maxTokens) {
        for (ChainOutcome.Attempt attempt : outcome.attempts()) {
            AiResponse response = attempt.response();
            BigDecimal cost = response == null ? BigDecimal.ZERO : costs.aiCostMicroUsd(response);
            trace.aiAttempts++;
            trace.aiCostUsdMicros = trace.aiCostUsdMicros.add(cost);
            telemetry.record(new AiAttempt(business.id(), trace.ref, attempt.provider(), attempt.model(),
                    response == null ? null : response.servedModel(), attempt.link(), attempt.attempt(),
                    attempt.result(), response == null ? null : response.stopReason(), attempt.latencyMs(),
                    response == null ? TokenUsage.of(0, 0) : response.usage(), cost, maxTokens,
                    attempt.effort(), attempt.reasoning()));
        }
    }

    /** Un timestamp ilegible no se arriesga: contestar fuera de la ventana de 24 h falla en WhatsApp. */
    private boolean withinReplyWindow(IncomingMessage message) {
        return message.sentAt() != null
                && Duration.between(message.sentAt(), clock.instant()).compareTo(replySettings.window()) <= 0;
    }

    private void send(Business business, IncomingMessage message, Trace trace, String text, YearMonth month,
            BigDecimal aiCost, SendReason reason) {
        send(business, message, trace, new OutgoingMessage.Text(text), month, aiCost, reason);
    }

    /** Una sola escritura de uso por respuesta, con la respuesta y su coste de IA. */
    private void send(Business business, IncomingMessage message, Trace trace, OutgoingMessage reply, YearMonth month,
            BigDecimal aiCost, SendReason reason) {
        long start = System.nanoTime();
        SendKind kind = switch (reply) {
            case OutgoingMessage.Text t -> SendKind.TEXTO;
            case OutgoingMessage.Buttons b -> SendKind.BOTONES;
            case OutgoingMessage.ListMenu l -> SendKind.LISTA;
        };
        Optional<String> outgoing;
        try {
            outgoing = reply instanceof OutgoingMessage.Text text
                    ? sender.sendText(business, message.contact(), text.body())
                    : sender.sendInteractive(business, message.contact(), reply);
        } catch (RuntimeException e) {
            recordSend(business, trace, reason, kind, null, resultOf(e),
                    e instanceof WhatsAppSendException failure ? failure.metaErrorCode() : null, start);
            // El coste de IA ya se ha gastado aunque el envío falle.
            if (aiCost.signum() > 0) {
                quotaPolicy.spend(business, month, 0, aiCost);
            }
            throw e;
        }
        recordSend(business, trace, reason, kind, outgoing.map(pseudonymizer::messageRef).orElse(null),
                SendResult.ACEPTADO, null, start);
        markAiNoticeGiven(trace);
        outgoing.ifPresent(this::rememberOutgoing);
        if (message.sentAt() != null) {
            trace.latencyMs = Duration.between(message.sentAt(), clock.instant()).toMillis();
        }
        BusinessMonthlyUsage total = quotaPolicy.spend(business, month, 1, aiCost);
        trace.monthReplies = total.replies();
        budgetNotices.afterSpend(business, quotaPolicy.limitsFor(business), month,
                quotaPolicy.monthCost(business, total, month));
    }

    /**
     * Recuerda el wamid saliente (por su referencia) para que su eco, si Meta lo mandara, no pause al
     * asistente. Es un refuerzo: si falla, el envío ya está hecho y no se tumba.
     */
    private void rememberOutgoing(String outgoingWamid) {
        try {
            processedMessages.registerIfNew(pseudonymizer.messageRef(outgoingWamid), clock.instant());
        } catch (RuntimeException e) {
            log.warn("No se pudo recordar un mensaje saliente: {}", SafeErrors.describe(e));
        }
    }

    private void recordSend(Business business, Trace trace, SendReason reason, SendKind kind, String outgoingRef,
            SendResult result, Integer metaErrorCode, long startNanos) {
        telemetry.record(new WhatsAppSend(business.id(), trace.hideContact ? null : trace.contact, trace.ref, outgoingRef,
                kind, reason, result, metaErrorCode, Duration.ofNanos(System.nanoTime() - startNanos).toMillis(), true));
    }

    private static SendResult resultOf(RuntimeException e) {
        if (!(e instanceof WhatsAppSendException failure)) {
            return SendResult.ERROR;
        }
        return switch (failure.kind()) {
            case ERROR_CLIENTE -> SendResult.ERROR_CLIENTE;
            case ERROR_SERVIDOR -> SendResult.ERROR_SERVIDOR;
            case TIMEOUT -> SendResult.TIMEOUT;
            case ERROR -> SendResult.ERROR;
        };
    }

    /**
     * Un aviso por contacto (pide una persona, una queja, una consulta pendiente, un posible abuso), que ya va como
     * mucho una vez por contacto y día: además, como mucho MAX_CONTACT_NOTICES_PER_HOUR contactos distintos por negocio
     * y hora. Al pasarse, un solo aviso de que siguen llegando, y el resto de la hora, nada: una avalancha de números
     * no inunda el correo del negocio (revisión del 29/10/2026, cuotas).
     */
    private void notifyContact(Business business, BusinessNotice notice) {
        LocalDateTime hour = LocalDateTime.now(clock).truncatedTo(ChronoUnit.HOURS);
        int distinct = usage.increment("avisos-contacto:%s:%s".formatted(business.id().value(), hour));
        if (distinct <= MAX_CONTACT_NOTICES_PER_HOUR) {
            businessNotifier.notify(business, notice);
        } else if (distinct == MAX_CONTACT_NOTICES_PER_HOUR + 1) {
            businessNotifier.notify(business, new BusinessNotice.ContactNoticesCapped(MAX_CONTACT_NOTICES_PER_HOUR));
        }
    }

    /**
     * Un aviso de cada tipo por negocio y hora. Si la IA cae o llega una tanda
     * de mensajes con retraso, el negocio recibe un correo, no uno por mensaje.
     */
    private void notifyHourly(Business business, BusinessNotice notice) {
        LocalDateTime hour = LocalDateTime.now(clock).truncatedTo(ChronoUnit.HOURS);
        if (usage.markOnce("notice:%s:%s:%s".formatted(business.id().value(), notice.kind(), hour))) {
            businessNotifier.notify(business, notice);
        }
    }

    /** Lo que se va sabiendo de un mensaje, para el evento atencion final. */
    private static final class Trace {

        private final String ref;
        private final Instant arrivedAt;
        private BusinessId business;
        /** El negocio entero, para avisarle si la atención falla. */
        private Business resolved;
        private ContactPseudonym contact;
        private Outcome outcome;
        private Reason reason;
        private Integer link;
        private String provider;
        private ReplyMode mode;
        private int aiAttempts;
        private Long latencyMs;
        private BigDecimal aiCostUsdMicros = BigDecimal.ZERO;
        private Long monthReplies;
        private boolean aiNotice;
        /** La marca del aviso de IA que lleva la respuesta, hasta que el envío salga. */
        private String aiNoticeKey;
        private String errorClass;
        /** En un tema de salud, el evento atencion no lleva el seudónimo del contacto (I10). */
        private boolean hideContact;
        private int guardBlocks;
        private GuardRule guardRule;
        /** Una nota de voz con la voz encendida: su mensaje_recibido va sin seudónimo (I10). */
        private boolean anonymousReceived;
        /** El mensaje ya ha quedado como consulta pendiente en el panel: el aviso de un fallo después no la repite. */
        private boolean questionRegistered;
        /** AUDIO desde que el mensaje entra en la etapa de voz, se transcriba o no. */
        private Origin origin = Origin.TEXTO;
        /** La nota de voz se ha escuchado con castellano y valenciano: el contacto venía escribiendo en valenciano. */
        private boolean valencianNote;
        private BigDecimal voiceCostUsdMicros = BigDecimal.ZERO;
        /** Los turnos de la memoria del contacto, leídos una vez por mensaje. */
        private List<ConversationTurn> turns;
        /** El idioma de lo último que escribió el contacto, para un mensaje que no lo dice. */
        private ReplyLanguage spokenBefore;

        private Trace(String ref, Instant arrivedAt) {
            this.ref = ref;
            this.arrivedAt = arrivedAt;
        }

        private AttentionResult end(Outcome outcome, Reason reason, AttentionResult result) {
            this.outcome = outcome;
            this.reason = reason;
            return result;
        }

        private void fail(RuntimeException e) {
            outcome = Outcome.IGNORADO;
            reason = Reason.ERROR;
            errorClass = e.getClass().getName();
        }

        private Attention attention() {
            return new Attention(business, hideContact ? null : contact, ref, outcome, reason, link, provider, mode,
                    aiAttempts, latencyMs, aiCostUsdMicros, monthReplies, aiNotice, errorClass, guardBlocks, guardRule,
                    origin, voiceCostUsdMicros);
        }
    }
}
