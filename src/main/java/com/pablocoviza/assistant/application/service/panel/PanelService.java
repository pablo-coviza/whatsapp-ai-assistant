package com.pablocoviza.assistant.application.service.panel;

import com.pablocoviza.assistant.application.port.out.AgendaPort;
import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.port.out.BusinessMailer;
import com.pablocoviza.assistant.application.port.out.BusinessRepository;
import com.pablocoviza.assistant.application.port.out.ContactActivityRepository;
import com.pablocoviza.assistant.application.port.out.ContactPauseRepository;
import com.pablocoviza.assistant.application.port.out.ConversationRepository;
import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.application.service.BusinessControls;
import com.pablocoviza.assistant.application.service.Pseudonymizer;
import com.pablocoviza.assistant.application.service.RandomId;
import com.pablocoviza.assistant.application.service.SafeErrors;
import com.pablocoviza.assistant.application.settings.ConversationSettings;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Panel;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.PanelAction;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.PanelResult;
import com.pablocoviza.assistant.domain.agenda.AgendaBlock;
import com.pablocoviza.assistant.domain.agenda.AgendaSettings;
import com.pablocoviza.assistant.domain.agenda.Interval;
import com.pablocoviza.assistant.domain.agenda.ListedAppointment;
import com.pablocoviza.assistant.domain.agenda.Professional;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.ConversationTurn;
import com.pablocoviza.assistant.domain.model.ExcludedContact;
import com.pablocoviza.assistant.domain.model.LearnedAnswer;
import com.pablocoviza.assistant.domain.model.PendingQuestion;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * El panel del negocio (docs/panel-negocio.md): el enlace mágico por correo y la sesión, y cada acción con sus
 * límites y su evento panel. Todo sale del negocio de la sesión: los ids se buscan siempre con el negocio delante,
 * así una sesión de un negocio no ve ni toca nada de otro. Lo que no cuadra es una PanelException con un motivo de
 * lista cerrada (400 en la API); lo que falla por debajo (Meta, Firestore) sube como RuntimeException (503).
 */
public class PanelService {

    /** Como mucho un enlace por negocio en cada tramo de 20 minutos. */
    public static final Duration LINK_SLOT = Duration.ofMinutes(20);
    /** Y como mucho estos enlaces por negocio y día: quien conozca el correo del negocio no le llena el buzón. */
    public static final int MAX_LINKS_PER_BUSINESS_PER_DAY = 5;
    /** Peticiones de enlace por IP y día, con cualquier correo: más que eso es alguien probando correos. */
    public static final int MAX_LINK_REQUESTS_PER_IP_PER_DAY = 10;
    public static final int MAX_ANSWER_CHARS = 600;
    public static final int MAX_LEARNED = 30;
    public static final int MAX_BLOCKS = 50;
    public static final int MAX_EXCLUDED = 100;
    public static final int MAX_RANGE_DAYS = 14;
    public static final Duration MAX_PAUSE = Duration.ofDays(31);
    /** Hasta dónde se miran los bloqueos pendientes: ninguno dura más de 31 días, así que caben todos los vivos. */
    static final Duration BLOCKS_HORIZON = Duration.ofDays(400);
    /** La ventana de 24 h de WhatsApp, con el mismo margen que la atención (assistant.reply.window). */
    public static final Duration ANSWER_WINDOW = Duration.ofHours(23).plusMinutes(50);
    private static final Logger log = LoggerFactory.getLogger(PanelService.class);

    /** Por qué no se ha hecho algo: el «motivo» de lista cerrada de la API. */
    public enum Problem {
        SIN_AGENDA, PROFESIONAL, TRAMO, FECHAS, LIMITE, TEXTO, TELEFONO, NO_EXISTE, YA_CONTESTADA, VENTANA_CERRADA
    }

    public static class PanelException extends RuntimeException {

        private final Problem problem;

        public PanelException(Problem problem) {
            super(problem.name());
            this.problem = problem;
        }

        public Problem problem() {
            return problem;
        }
    }

    /** El canje del enlace: la sesión si vale, o por qué no (rechazado, caducado, usado). */
    public record Exchange(PanelResult result, String session, Instant expiresAt) {
    }

    /** Una sesión válida del panel: el negocio manda. */
    public record PanelSession(Business business, Instant expiresAt) {
    }

    public record Summary(String name, boolean agenda, List<Professional> professionals, Instant pausedUntil,
            LocalDate today) {
    }

    public record Agenda(List<ListedAppointment> appointments, List<AgendaBlock> blocks) {
    }

    /** Una consulta pendiente tal como la ve el negocio: con lo que preguntó el cliente si sigue en la memoria de 24 h. */
    public record QuestionView(String id, Instant askedAt, String hint, String question, boolean answerable) {
    }

    /** La respuesta a una consulta: si se guardó también como aprendida (puede fallar después de enviar). */
    public record Answered(boolean learned) {
    }

    private final BusinessRepository businesses;
    private final PanelLinks links;
    private final UsageRepository usage;
    private final BusinessMailer mailer;
    private final AgendaPort agenda;
    private final BusinessControls controls;
    private final ContactPauseRepository contactPauses;
    private final ContactActivityRepository activity;
    private final WhatsAppSender sender;
    private final Pseudonymizer pseudonymizer;
    private final ConversationRepository conversations;
    private final ConversationSettings conversation;
    private final AttentionTelemetry telemetry;
    private final Clock clock;
    private final ZoneId zone;
    private final Executor executor;

    public PanelService(BusinessRepository businesses, PanelLinks links, UsageRepository usage, BusinessMailer mailer,
            AgendaPort agenda, BusinessControls controls, ContactPauseRepository contactPauses,
            ContactActivityRepository activity, WhatsAppSender sender, Pseudonymizer pseudonymizer,
            ConversationRepository conversations, ConversationSettings conversation, AttentionTelemetry telemetry,
            Clock clock, ZoneId zone, Executor executor) {
        this.businesses = businesses;
        this.links = links;
        this.usage = usage;
        this.mailer = mailer;
        this.agenda = agenda;
        this.controls = controls;
        this.contactPauses = contactPauses;
        this.activity = activity;
        this.sender = sender;
        this.pseudonymizer = pseudonymizer;
        this.conversations = conversations;
        this.conversation = conversation;
        this.telemetry = telemetry;
        this.clock = clock;
        this.zone = zone;
        this.executor = executor;
    }

    public ZoneId zone() {
        return zone;
    }

    // ------------------------------------------------------------------------------------------ acceso

    /**
     * El enlace mágico al correo del negocio con ese correo de avisos (sin distinguir mayúsculas). Todo va en segundo
     * plano (executor) y vuelve al momento, pase lo que pase: la página contesta lo mismo y tarda lo mismo sea o no el
     * correo de un negocio, así nadie averigua por la respuesta qué correos son de un negocio (revisión del
     * 29/10/2026, seguridad). Los topes: por IP y día, con cualquier correo; por negocio, uno cada 20 minutos y
     * MAX_LINKS_PER_BUSINESS_PER_DAY al día. El correo que se escribe en la página solo sirve para encontrar el
     * negocio: el enlace va siempre a la dirección de su ficha. clientIp: la del visitante, que solo se cuenta por su
     * seudónimo. panelUrl: la dirección del panel, «https://host/panel», sin «#»: el token va detrás. Lo que pasa
     * queda en los eventos panel.
     */
    public void requestLink(String email, String panelUrl, String clientIp) {
        executor.execute(() -> {
            try {
                requestLinkNow(email, panelUrl, clientIp == null ? "" : clientIp);
            } catch (RuntimeException e) {
                log.error("Error al pedir un enlace del panel: {}", SafeErrors.describe(e));
                telemetry.record(new Panel(null, PanelAction.ENLACE_PEDIDO, PanelResult.ERROR));
            }
        });
    }

    private void requestLinkNow(String email, String panelUrl, String clientIp) {
        Instant now = clock.instant();
        LocalDate today = LocalDate.ofInstant(now, zone);
        String ip = pseudonymizer.webPseudonymOf("panel-ip:" + clientIp).value();
        if (usage.increment("panel-ip:%s:%s".formatted(ip, today)) > MAX_LINK_REQUESTS_PER_IP_PER_DAY) {
            telemetry.record(new Panel(null, PanelAction.ENLACE_PEDIDO, PanelResult.LIMITE));
            return;
        }
        Optional<Business> found = email == null ? Optional.empty() : businesses.findByOwnerEmail(email.strip());
        if (found.isEmpty() || found.get().ownerEmailAddress().isEmpty()) {
            telemetry.record(new Panel(null, PanelAction.ENLACE_PEDIDO, PanelResult.RECHAZADO));
            return;
        }
        Business business = found.get();
        long slot = now.getEpochSecond() / LINK_SLOT.toSeconds();
        if (!usage.markOnce("panel-enlace:%s:%d".formatted(business.id().value(), slot))
                || usage.increment("panel-enlace-dia:%s:%s".formatted(business.id().value(), today)) > MAX_LINKS_PER_BUSINESS_PER_DAY) {
            telemetry.record(new Panel(business.id(), PanelAction.ENLACE_PEDIDO, PanelResult.LIMITE));
            return;
        }
        telemetry.record(new Panel(business.id(), PanelAction.ENLACE_PEDIDO, PanelResult.OK));
        String token = links.link(business.id(), now.plus(PanelLinks.LINK_VALIDITY));
        try {
            mailer.send(business, business.ownerEmailAddress().get(), linkSubject(business),
                    linkText(business, panelUrl + "#" + token));
        } catch (RuntimeException e) {
            log.error("No se pudo mandar el enlace del panel negocio={}: {}", business.id().value(), SafeErrors.describe(e));
            telemetry.record(new Panel(business.id(), PanelAction.ENLACE_ENVIADO, PanelResult.ERROR));
            return;
        }
        telemetry.record(new Panel(business.id(), PanelAction.ENLACE_ENVIADO, PanelResult.OK));
    }

    /** Con el nombre del negocio: quien lo recibe sabe de qué es antes de abrirlo. */
    static String linkSubject(Business business) {
        return "Tu enlace al panel de " + business.name();
    }

    /**
     * El correo del enlace: dice que lo ha pedido él, hace un momento, y el enlace va solo en su línea. Corto y sin
     * «pulsa aquí»: el de antes cayó en spam en Gmail (20/11/2026).
     */
    static String linkText(Business business, String url) {
        return "Has pedido entrar en el panel de " + business.name() + " hace un momento.\n\n"
                + "Este es tu enlace:\n"
                + url + "\n\n"
                + "Vale " + PanelLinks.LINK_VALIDITY.toMinutes() + " minutos y una sola vez. Si no lo has pedido tú, no"
                + " hagas nada: sin este correo nadie entra.";
    }

    /** El enlace por una sesión de 8 horas. La marca de uso único va antes de dar la sesión. */
    public Exchange exchange(String linkToken) {
        Optional<PanelLinks.Token> parsed = links.parse(PanelLinks.Kind.LINK, linkToken);
        if (parsed.isEmpty()) {
            return rejected(null, PanelResult.RECHAZADO);
        }
        PanelLinks.Token token = parsed.get();
        Instant now = clock.instant();
        if (token.expired(now)) {
            return rejected(token.business(), PanelResult.CADUCADO);
        }
        if (businesses.findById(token.business()).isEmpty()) {
            return rejected(token.business(), PanelResult.RECHAZADO);
        }
        if (!usage.markOnce(token.usageKey())) {
            return rejected(token.business(), PanelResult.USADO);
        }
        Instant expiresAt = now.plus(PanelLinks.SESSION_VALIDITY);
        String session = links.session(token.business(), expiresAt);
        telemetry.record(new Panel(token.business(), PanelAction.SESION, PanelResult.OK));
        return new Exchange(PanelResult.OK, session, expiresAt);
    }

    private Exchange rejected(BusinessId business, PanelResult result) {
        telemetry.record(new Panel(business, PanelAction.SESION, result));
        return new Exchange(result, null, null);
    }

    /** La sesión de un token de sesión válido y sin caducar, de un negocio que existe. */
    public Optional<PanelSession> authenticate(String sessionToken) {
        Instant now = clock.instant();
        return links.parse(PanelLinks.Kind.SESSION, sessionToken)
                .filter(token -> !token.expired(now))
                .flatMap(token -> businesses.findById(token.business())
                        .map(business -> new PanelSession(business, token.expiresAt())));
    }

    // ------------------------------------------------------------------------------------------ resumen y citas

    public Summary summary(Business business) {
        Optional<AgendaSettings> settings = business.agendaSettings();
        Instant now = clock.instant();
        Instant pausedUntil = controls.pauses().pausedUntil(business.id()).filter(until -> until.isAfter(now)).orElse(null);
        return new Summary(business.name(), settings.isPresent(),
                settings.map(AgendaSettings::professionals).orElse(List.of()), pausedUntil, LocalDate.ofInstant(now, zone));
    }

    /** Las citas y los bloqueos de [from, to], ambos incluidos, 14 días como mucho. Sin agenda, nada. */
    public Agenda agenda(Business business, LocalDate from, LocalDate to) {
        if (from == null || to == null || from.isAfter(to) || ChronoUnit.DAYS.between(from, to) >= MAX_RANGE_DAYS) {
            throw new PanelException(Problem.FECHAS);
        }
        if (business.agendaSettings().isEmpty()) {
            return new Agenda(List.of(), List.of());
        }
        Instant start = from.atStartOfDay(zone).toInstant();
        Instant end = to.plusDays(1).atStartOfDay(zone).toInstant();
        return new Agenda(agenda.appointmentsOf(business.id(), start, end), agenda.blocksOf(business.id(), start, end));
    }

    // ------------------------------------------------------------------------------------------ bloqueos

    /** Cierra un tramo de un profesional (hora del negocio): de 5 minutos a 31 días, que no haya acabado ya. */
    public AgendaBlock block(Business business, String professional, LocalDateTime from, LocalDateTime to,
            AgendaBlock.Reason reason) {
        AgendaSettings settings = business.agendaSettings().orElseThrow(() -> new PanelException(Problem.SIN_AGENDA));
        if (professional == null || settings.professional(professional).isEmpty()) {
            throw new PanelException(Problem.PROFESIONAL);
        }
        if (from == null || to == null || reason == null) {
            throw new PanelException(Problem.TRAMO);
        }
        Instant now = clock.instant();
        Instant start = from.atZone(zone).toInstant();
        Instant end = to.atZone(zone).toInstant();
        Duration length = Duration.between(start, end);
        if (!start.isBefore(end) || length.compareTo(AgendaBlock.MIN_LENGTH) < 0
                || length.compareTo(AgendaBlock.MAX_LENGTH) > 0 || !end.isAfter(now)) {
            throw new PanelException(Problem.TRAMO);
        }
        if (agenda.blocksOf(business.id(), now, now.plus(BLOCKS_HORIZON)).size() >= MAX_BLOCKS) {
            telemetry.record(new Panel(business.id(), PanelAction.BLOQUEO, PanelResult.LIMITE));
            throw new PanelException(Problem.LIMITE);
        }
        AgendaBlock created = agenda.block(RandomId.next(), business.id(), professional, new Interval(start, end), reason);
        telemetry.record(new Panel(business.id(), PanelAction.BLOQUEO, PanelResult.OK));
        return created;
    }

    /** Los bloqueos pendientes del negocio (los que no han acabado), por orden de inicio; sin agenda, ninguno. */
    public List<AgendaBlock> blocks(Business business) {
        if (business.agendaSettings().isEmpty()) {
            return List.of();
        }
        Instant now = clock.instant();
        return agenda.blocksOf(business.id(), now, now.plus(BLOCKS_HORIZON));
    }

    public boolean unblock(Business business, String blockId) {
        boolean removed = RandomId.valid(blockId) && agenda.unblock(business.id(), blockId);
        telemetry.record(new Panel(business.id(), PanelAction.DESBLOQUEO, removed ? PanelResult.OK : PanelResult.RECHAZADO));
        return removed;
    }

    // ------------------------------------------------------------------------------------------ el asistente

    /** Calla al asistente con todos los clientes del negocio hasta esa hora (del negocio), 31 días como mucho. */
    public Instant silence(Business business, LocalDateTime untilLocal) {
        if (untilLocal == null) {
            throw new PanelException(Problem.TRAMO);
        }
        Instant now = clock.instant();
        Instant until = untilLocal.atZone(zone).toInstant();
        if (!until.isAfter(now) || until.isAfter(now.plus(MAX_PAUSE))) {
            throw new PanelException(Problem.TRAMO);
        }
        controls.pauses().pause(business.id(), until);
        telemetry.record(new Panel(business.id(), PanelAction.CALLAR, PanelResult.OK));
        return until;
    }

    public void resume(Business business) {
        controls.pauses().resume(business.id());
        telemetry.record(new Panel(business.id(), PanelAction.REACTIVAR, PanelResult.OK));
    }

    // ------------------------------------------------------------------------------------------ excluidos

    public List<ExcludedContact> excluded(Business business) {
        return controls.excluded().list(business.id());
    }

    /**
     * Excluye un número, escrito como sale en WhatsApp (con el prefijo del país; en España, nueve cifras valen). Se
     * guarda su seudónimo y las tres últimas cifras: el número no.
     */
    public ExcludedContact exclude(Business business, String phone) {
        ContactId contact = contactId(business, phone);
        if (controls.excluded().list(business.id()).size() >= MAX_EXCLUDED) {
            telemetry.record(new Panel(business.id(), PanelAction.EXCLUIR, PanelResult.LIMITE));
            throw new PanelException(Problem.LIMITE);
        }
        ExcludedContact excluded = new ExcludedContact(pseudonymizer.pseudonymOf(business.id(), contact),
                ExcludedContact.hintOf(contact), clock.instant());
        controls.excluded().exclude(business.id(), excluded);
        telemetry.record(new Panel(business.id(), PanelAction.EXCLUIR, PanelResult.OK));
        return excluded;
    }

    public boolean readmit(Business business, String pseudonym) {
        ContactPseudonym contact;
        try {
            contact = new ContactPseudonym(pseudonym == null ? "" : pseudonym);
        } catch (IllegalArgumentException e) {
            throw new PanelException(Problem.NO_EXISTE);
        }
        if (!controls.excluded().isExcluded(business.id(), contact)) {
            telemetry.record(new Panel(business.id(), PanelAction.READMITIR, PanelResult.RECHAZADO));
            return false;
        }
        controls.excluded().readmit(business.id(), contact);
        telemetry.record(new Panel(business.id(), PanelAction.READMITIR, PanelResult.OK));
        return true;
    }

    private static ContactId contactId(Business business, String phone) {
        String digits = phone == null ? "" : phone.replaceAll("[\\s().+-]", "");
        if (digits.length() == 9 && Business.DEFAULT_COUNTRY.equals(business.country())) {
            digits = "34" + digits;
        }
        try {
            return new ContactId(digits);
        } catch (IllegalArgumentException e) {
            throw new PanelException(Problem.TELEFONO);
        }
    }

    // ------------------------------------------------------------------------------------------ consultas

    public List<QuestionView> questions(Business business) {
        Instant now = clock.instant();
        List<QuestionView> views = new ArrayList<>();
        for (PendingQuestion question : controls.questions().pending(business.id())) {
            views.add(new QuestionView(question.id(), question.askedAt(), question.hint(), questionText(business, question),
                    answerable(business, question, now)));
        }
        return views;
    }

    /**
     * La respuesta del negocio al cliente, tal cual (sin validador: el negocio es la fuente de la verdad), con el
     * nombre del negocio delante; cierra la consulta, reanuda al asistente con ese cliente y, si se pide, la guarda
     * como aprendida con la pregunta que resume el negocio. Con la ventana de 24 h cerrada no se manda nada.
     */
    public Answered answer(Business business, String id, String text, boolean learn, String learnedQuestion) {
        PendingQuestion question = controls.questions().find(business.id(), RandomId.valid(id) ? id : "-").orElseThrow(() -> {
            telemetry.record(new Panel(business.id(), PanelAction.RESPUESTA, PanelResult.RECHAZADO));
            return new PanelException(Problem.NO_EXISTE);
        });
        if (question.status() != PendingQuestion.Status.PENDIENTE) {
            telemetry.record(new Panel(business.id(), PanelAction.RESPUESTA, PanelResult.RECHAZADO));
            throw new PanelException(Problem.YA_CONTESTADA);
        }
        String reply = text == null ? "" : text.strip();
        if (reply.isEmpty() || reply.length() > MAX_ANSWER_CHARS) {
            throw new PanelException(Problem.TEXTO);
        }
        Instant now = clock.instant();
        LearnedAnswer toLearn = learn ? newLearned(business, learnedQuestion, reply, now) : null;
        if (!answerable(business, question, now)) {
            telemetry.record(new Panel(business.id(), PanelAction.RESPUESTA, PanelResult.VENTANA_CERRADA));
            throw new PanelException(Problem.VENTANA_CERRADA);
        }
        String message = business.name() + " te contesta:\n\n" + reply;
        try {
            sender.sendText(business, question.phone(), message);
        } catch (RuntimeException e) {
            log.error("No se pudo mandar la respuesta del panel negocio={}: {}", business.id().value(), SafeErrors.describe(e));
            telemetry.record(new Panel(business.id(), PanelAction.RESPUESTA, PanelResult.ERROR));
            throw e;
        }
        controls.questions().update(question.with(PendingQuestion.Status.CONTESTADA));
        telemetry.record(new Panel(business.id(), PanelAction.RESPUESTA, PanelResult.OK));
        afterSend(business, question, message, now);
        boolean learned = false;
        if (toLearn != null) {
            try {
                controls.learned().add(business.id(), toLearn);
                telemetry.record(new Panel(business.id(), PanelAction.APRENDIDA, PanelResult.OK));
                learned = true;
            } catch (RuntimeException e) {
                log.warn("No se pudo guardar la respuesta aprendida: {}", SafeErrors.describe(e));
                telemetry.record(new Panel(business.id(), PanelAction.APRENDIDA, PanelResult.ERROR));
            }
        }
        return new Answered(learned);
    }

    /** Ya enviada: lo demás es refuerzo y no tumba la respuesta si falla. */
    private void afterSend(Business business, PendingQuestion question, String message, Instant now) {
        try {
            contactPauses.endPause(business.id(), question.contact());
        } catch (RuntimeException e) {
            log.warn("No se pudo acabar la pausa del contacto: {}", SafeErrors.describe(e));
        }
        if (conversation.enabled()) {
            try {
                conversations.append(business.id(), question.contact(),
                        List.of(new ConversationTurn(ConversationTurn.Speaker.ASISTENTE, message, now)),
                        conversation.maxTurns(), now.minus(conversation.retention()), now.plus(conversation.retention()));
            } catch (RuntimeException e) {
                log.warn("No se pudo guardar la respuesta en la memoria del contacto: {}", SafeErrors.describe(e));
            }
        }
        try {
            usage.addBusinessUsage(business.id(), YearMonth.from(LocalDate.ofInstant(now, zone)), 1, BigDecimal.ZERO);
        } catch (RuntimeException e) {
            log.warn("No se pudo contar la respuesta del panel: {}", SafeErrors.describe(e));
        }
    }

    private boolean answerable(Business business, PendingQuestion question, Instant now) {
        try {
            return activity.lastInboundAt(business.id(), question.contact())
                    .filter(at -> Duration.between(at, now).compareTo(ANSWER_WINDOW) < 0)
                    .isPresent();
        } catch (RuntimeException e) {
            log.warn("No se pudo leer la hora del último mensaje del contacto: {}", SafeErrors.describe(e));
            return false;
        }
    }

    /** Lo que preguntó el cliente, si sigue en la memoria de 24 h: el último turno suyo hasta apuntarse la consulta. */
    private String questionText(Business business, PendingQuestion question) {
        if (!conversation.enabled()) {
            return null;
        }
        try {
            String text = null;
            Instant limit = question.askedAt().plusSeconds(60);
            for (ConversationTurn turn : conversations.recent(business.id(), question.contact(),
                    question.askedAt().minus(Duration.ofMinutes(5)))) {
                if (turn.speaker() == ConversationTurn.Speaker.CLIENTE && !turn.at().isAfter(limit)) {
                    text = turn.text();
                }
            }
            return text;
        } catch (RuntimeException e) {
            log.warn("No se pudo leer la memoria del contacto: {}", SafeErrors.describe(e));
            return null;
        }
    }

    // ------------------------------------------------------------------------------------------ aprendidas

    public List<LearnedAnswer> learned(Business business) {
        return controls.learned().list(business.id());
    }

    /** Una respuesta aprendida sin consulta de por medio: la pregunta y la respuesta, en palabras del negocio. */
    public LearnedAnswer learn(Business business, String question, String answer) {
        LearnedAnswer learned = newLearned(business, question, answer, clock.instant());
        controls.learned().add(business.id(), learned);
        telemetry.record(new Panel(business.id(), PanelAction.APRENDIDA, PanelResult.OK));
        return learned;
    }

    public boolean forget(Business business, String id) {
        boolean removed = RandomId.valid(id) && controls.learned().remove(business.id(), id);
        telemetry.record(new Panel(business.id(), PanelAction.OLVIDADA, removed ? PanelResult.OK : PanelResult.RECHAZADO));
        return removed;
    }

    private LearnedAnswer newLearned(Business business, String question, String answer, Instant now) {
        if (controls.learned().list(business.id()).size() >= MAX_LEARNED) {
            telemetry.record(new Panel(business.id(), PanelAction.APRENDIDA, PanelResult.LIMITE));
            throw new PanelException(Problem.LIMITE);
        }
        try {
            return new LearnedAnswer(RandomId.next(), question == null ? "" : question, answer == null ? "" : answer, now);
        } catch (IllegalArgumentException e) {
            throw new PanelException(Problem.TEXTO);
        }
    }
}
