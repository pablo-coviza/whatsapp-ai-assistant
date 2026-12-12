package com.pablocoviza.assistant.application.service.booking;

import com.pablocoviza.assistant.application.port.out.AgendaPort;
import com.pablocoviza.assistant.application.port.out.AgendaPort.BookResult;
import com.pablocoviza.assistant.application.port.out.AgendaPort.CancelResult;
import com.pablocoviza.assistant.application.port.out.AgendaPort.RescheduleResult;
import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.port.out.BusinessNotifier;
import com.pablocoviza.assistant.application.port.out.ConsentRepository;
import com.pablocoviza.assistant.application.port.out.PendingQuestionRepository;
import com.pablocoviza.assistant.application.port.out.ProposalRepository;
import com.pablocoviza.assistant.application.port.out.ProposalRepository.Claim;
import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.application.service.PanelQuestions;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Booking;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.BookingAction;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.BookingEntry;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.BookingStep;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.BookingUnderstood;
import com.pablocoviza.assistant.application.service.booking.BookingRequest.DayPart;
import com.pablocoviza.assistant.application.service.booking.BookingRequest.TimeMode;
import com.pablocoviza.assistant.application.service.booking.BookingRequest.When;
import com.pablocoviza.assistant.application.service.booking.BookingChoice.Attend;
import com.pablocoviza.assistant.application.service.booking.BookingChoice.ChangeDays;
import com.pablocoviza.assistant.application.service.booking.BookingChoice.ChangeHour;
import com.pablocoviza.assistant.application.service.booking.BookingChoice.ChangeHours;
import com.pablocoviza.assistant.application.service.booking.BookingChoice.Confirm;
import com.pablocoviza.assistant.application.service.booking.BookingChoice.Days;
import com.pablocoviza.assistant.application.service.booking.BookingChoice.Detail;
import com.pablocoviza.assistant.application.service.booking.BookingChoice.Discard;
import com.pablocoviza.assistant.application.service.booking.BookingChoice.Hour;
import com.pablocoviza.assistant.application.service.booking.BookingChoice.Hours;
import com.pablocoviza.assistant.application.service.booking.BookingChoice.ReminderAnswer;
import com.pablocoviza.assistant.application.service.booking.BookingChoice.Request;
import com.pablocoviza.assistant.application.service.booking.BookingChoice.ShowMine;
import com.pablocoviza.assistant.application.service.booking.BookingChoice.ShowServices;
import com.pablocoviza.assistant.application.service.booking.BookingChoice.StartCancel;
import com.pablocoviza.assistant.application.service.booking.BookingChoice.StartChange;
import com.pablocoviza.assistant.domain.agenda.AgendaCustomer;
import com.pablocoviza.assistant.domain.agenda.AgendaSettings;
import com.pablocoviza.assistant.domain.agenda.Appointment;
import com.pablocoviza.assistant.domain.agenda.BookableService;
import com.pablocoviza.assistant.domain.agenda.BusyInterval;
import com.pablocoviza.assistant.domain.agenda.Interval;
import com.pablocoviza.assistant.domain.agenda.Professional;
import com.pablocoviza.assistant.domain.agenda.Proposal;
import com.pablocoviza.assistant.domain.agenda.SlotCalculator;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.ReminderConsent;
import com.pablocoviza.assistant.domain.model.BusinessNotice;
import com.pablocoviza.assistant.domain.model.IncomingMessage;
import com.pablocoviza.assistant.domain.model.OutgoingMessage;
import com.pablocoviza.assistant.domain.model.OutgoingMessage.Button;
import com.pablocoviza.assistant.domain.model.OutgoingMessage.Buttons;
import com.pablocoviza.assistant.domain.model.OutgoingMessage.ListMenu;
import com.pablocoviza.assistant.domain.model.OutgoingMessage.Row;
import com.pablocoviza.assistant.domain.model.OutgoingMessage.Text;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * La cita por WhatsApp (docs/agenda-citas.md): la frase del cliente la entiende el código (BookingRequestParser),
 * los huecos y los menús los construye el código, las propuestas se guardan y hay un único efecto, al pulsar el botón de confirmar de una propuesta vigente del mismo contacto (I5). El modelo
 * no interviene. Cada efecto lleva la clave de su propuesta (I6), se relee en la agenda y solo entonces se
 * dice «Hecho» (I4).
 *
 * <p>Devuelve qué contestar; enviarlo, contar la respuesta y el evento atencion son de AttendMessageService.
 * Emite un evento cita por cada mensaje que atiende. Nunca registra textos, ids de citas ni de propuestas.
 */
public class BookingService {

    /** Lo que tiene una pulsación para acabar antes de que otra pueda repetirla con la misma clave. */
    static final Duration LEASE = Duration.ofSeconds(60);
    /** Filas por página: la décima es «Más días» o «Más horas» (WhatsApp admite 10). */
    static final int PAGE = 9;
    private static final int MAX_LEAD_MINUTES = 99_999;
    /** Huecos que se sugieren en botones; el tercero es el menú completo. */
    private static final int SUGGESTED = 2;
    /** Desde aquí, «por la tarde». */
    private static final LocalTime AFTERNOON_FROM = LocalTime.of(14, 0);

    /** La versión del texto con el que se pide el permiso de los recordatorios: la prueba del permiso la lleva. */
    static final String CONSENT_TEXT_VERSION = "v1";
    static final String CONSENT_QUESTION = "¿Te lo recuerdo el día antes por aquí? Solo te escribo para eso.";

    private final AgendaPort agenda;
    private final ProposalRepository proposals;
    private final UsageRepository usage;
    private final BusinessNotifier notifier;
    private final ConsentRepository consents;
    private final AttentionTelemetry telemetry;
    private final Clock clock;
    private final ZoneId zone;
    /** Las consultas pendientes del panel, para la cita sin comprobar; null, sin panel. */
    private final PendingQuestionRepository questions;
    private final SecureRandom random = new SecureRandom();

    public BookingService(AgendaPort agenda, ProposalRepository proposals, UsageRepository usage,
            BusinessNotifier notifier, ConsentRepository consents, AttentionTelemetry telemetry, Clock clock, ZoneId zone) {
        this(agenda, proposals, usage, notifier, consents, telemetry, clock, zone, null);
    }

    public BookingService(AgendaPort agenda, ProposalRepository proposals, UsageRepository usage,
            BusinessNotifier notifier, ConsentRepository consents, AttentionTelemetry telemetry, Clock clock, ZoneId zone,
            PendingQuestionRepository questions) {
        this.questions = questions;
        this.agenda = agenda;
        this.proposals = proposals;
        this.usage = usage;
        this.notifier = notifier;
        this.consents = consents;
        this.telemetry = telemetry;
        this.clock = clock;
        this.zone = zone;
    }

    /**
     * Qué contestar. message es null si no hay que contestar nada (una pulsación repetida). optOutByVoice: el cliente
     * ha dicho «baja» en una nota de voz; el permiso no se toca y la atención le explica que la escriba.
     */
    public record Reply(OutgoingMessage message, boolean optOutByVoice) {

        public Reply(OutgoingMessage message) {
            this(message, false);
        }

        static final Reply OPT_OUT_BY_VOICE = new Reply(null, true);
    }

    /**
     * Un texto del cliente: vacío si no es de cita y lo contesta la IA. sentAt: el timestamp de Meta del mensaje;
     * «mañana» cuenta desde ese día, no desde el de proceso (null: desde ahora).
     */
    public Optional<Reply> onText(Business business, AgendaCustomer customer, String text, Instant sentAt,
            String messageRef) {
        return onText(business, customer, text, sentAt, messageRef, false);
    }

    /**
     * voice: el texto es la transcripción de una nota de voz. Sigue el mismo camino (ninguna rama de un texto escribe
     * en la agenda: solo el botón de confirmar), menos «baja»: una transcripción no retira el permiso de los
     * recordatorios (docs/voz/03-diseno.md, 3.8).
     */
    public Optional<Reply> onText(Business business, AgendaCustomer customer, String text, Instant sentAt,
            String messageRef, boolean voice) {
        Optional<Ctx> found = context(business, customer, messageRef, BookingEntry.TEXTO);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        LocalDate today = found.get().slots.localDate(sentAt == null ? found.get().now : sentAt);
        BookingRequest request = BookingRequestParser.parse(text, found.get().settings.services(),
                found.get().settings.professionals(), today);
        Ctx ctx = found.get().understanding(request);
        return switch (request.intent()) {
            case YES -> resendLatest(ctx);
            case MANAGE -> Optional.of(mine(ctx));
            case CANCEL -> Optional.of(cancelByText(ctx, request.when()));
            case CHANGE -> Optional.of(changeByText(ctx, request.when()));
            case BOOK -> Optional.of(request.specific() ? bookByText(ctx, request) : start(ctx));
            case OPT_OUT -> ctx.settings.reminders() == null ? Optional.empty()
                    : voice ? Optional.of(Reply.OPT_OUT_BY_VOICE)
                    : Optional.of(consent(ctx, false, "Hecho: no te mando más recordatorios."));
            case NONE -> Optional.empty();
        };
    }

    /**
     * La pulsación de un botón o de una fila: vacío si el negocio no tiene agenda. Un id que no es de la cita
     * (o falsificado) recibe «esa opción ya no vale».
     */
    public Optional<Reply> onChoice(Business business, AgendaCustomer customer, IncomingMessage.Choice choice,
            String messageRef) {
        BookingEntry entry = switch (choice.source()) {
            case BUTTON -> BookingEntry.BOTON;
            case LIST -> BookingEntry.LISTA;
            case TEMPLATE -> BookingEntry.PLANTILLA;
        };
        Optional<Ctx> found = context(business, customer, messageRef, entry);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Ctx ctx = found.get();
        Optional<BookingChoice> parsed = BookingChoice.parse(choice.id());
        // Confirmar y descartar solo van en botones: el mismo id llegando como fila de lista no sale de un menú
        // del asistente.
        boolean buttonOnly = parsed.filter(c -> c instanceof Confirm || c instanceof Discard).isPresent();
        if (parsed.isEmpty() || (buttonOnly && entry != BookingEntry.BOTON)) {
            return Optional.of(invalid(ctx, null));
        }
        return Optional.of(switch (parsed.get()) {
            case ShowServices c -> services(ctx, agenda.upcoming(ctx.business.id(), customer, ctx.now), When.ANY, null,
                    c.from());
            case ShowMine c -> mine(ctx);
            case Request c -> service(ctx, c.service()).map(s -> suggestBooking(ctx, s, c.when(), known(ctx, c.professional())))
                    .orElseGet(() -> invalid(ctx, BookingAction.RESERVAR));
            case Days c -> service(ctx, c.service()).map(s -> days(ctx, s, null, c.from(), null, known(ctx, c.professional())))
                    .orElseGet(() -> invalid(ctx, BookingAction.RESERVAR));
            case Hours c -> service(ctx, c.service())
                    .map(s -> hours(ctx, s, null, c.date(), c.from(), null, known(ctx, c.professional())))
                    .orElseGet(() -> invalid(ctx, BookingAction.RESERVAR));
            case Hour c -> service(ctx, c.service()).map(s -> propose(ctx, s, null, c.start(), known(ctx, c.professional())))
                    .orElseGet(() -> invalid(ctx, BookingAction.RESERVAR));
            case ChangeDays c -> own(ctx, c.appointment()).flatMap(a -> withService(ctx, a))
                    .map(a -> days(ctx, a.service(), a.appointment(), c.from(), null, null))
                    .orElseGet(() -> invalid(ctx, BookingAction.CAMBIAR));
            case ChangeHours c -> own(ctx, c.appointment()).flatMap(a -> withService(ctx, a))
                    .map(a -> hours(ctx, a.service(), a.appointment(), c.date(), c.from(), null, null))
                    .orElseGet(() -> invalid(ctx, BookingAction.CAMBIAR));
            case ChangeHour c -> own(ctx, c.appointment()).flatMap(a -> withService(ctx, a))
                    .map(a -> propose(ctx, a.service(), a.appointment(), c.start(), null))
                    .orElseGet(() -> invalid(ctx, BookingAction.CAMBIAR));
            case StartChange c -> own(ctx, c.appointment()).flatMap(a -> withService(ctx, a))
                    .map(a -> days(ctx, a.service(), a.appointment(), ctx.slots.today(ctx.now), null, null))
                    .orElseGet(() -> invalid(ctx, BookingAction.CAMBIAR));
            case StartCancel c -> own(ctx, c.appointment()).map(a -> proposeCancel(ctx, a))
                    .orElseGet(() -> invalid(ctx, BookingAction.CANCELAR));
            case Detail c -> own(ctx, c.appointment()).map(a -> detail(ctx, a)).orElseGet(() -> invalid(ctx, null));
            case Confirm c -> confirm(ctx, c.proposal());
            case Discard c -> discard(ctx, c.proposal());
            case Attend c -> own(ctx, c.appointment()).map(a -> attend(ctx, a)).orElseGet(() -> invalid(ctx, null));
            case ReminderAnswer c -> consent(ctx, c.yes(), c.yes()
                    ? "Hecho: te escribo el día antes a las 18:00 para recordártela. Si cambias de idea, escribe BAJA."
                    : "Vale, sin recordatorios.");
        });
    }

    /**
     * El texto que ha escrito la IA: si afirma una cita (solo el código puede, tras releer), no se envía y
     * sale la entrada de la cita en su lugar. Vacío si se puede enviar.
     */
    public Optional<Reply> onAiReply(Business business, AgendaCustomer customer, String aiText, String messageRef) {
        if (!BookingIntent.claimsBooking(aiText)) {
            return Optional.empty();
        }
        return context(business, customer, messageRef, BookingEntry.GUARDA_IA).map(this::start);
    }

    // Entradas y menús.

    /** Pedir cita: si ya tiene alguna, el menú; si no, directo a los servicios. */
    private Reply start(Ctx ctx) {
        List<Appointment> upcoming = agenda.upcoming(ctx.business.id(), ctx.customer, ctx.now);
        if (upcoming.isEmpty()) {
            return services(ctx, upcoming, When.ANY, null, 0);
        }
        String body = upcoming.size() == 1 ? "Tienes una cita pendiente. ¿Qué quieres hacer?"
                : "Tienes " + upcoming.size() + " citas pendientes. ¿Qué quieres hacer?";
        return reply(ctx, BookingStep.MENU, null, null, new Buttons(body, List.of(
                new Button(new ShowServices().id(), "Pedir otra cita"),
                new Button(new ShowMine().id(), "Ver mis citas"))));
    }

    /**
     * La lista de servicios, de 9 en 9 (la décima fila es «Más servicios»). when y professional: lo que pidió en
     * su frase; viajan en el id de cada fila. from: la primera fila de esta página.
     */
    private Reply services(Ctx ctx, List<Appointment> upcoming, When when, String professional, int from) {
        if (upcoming.size() >= ctx.settings.maxUpcoming()) {
            return limitUpcoming(ctx, upcoming.size());
        }
        List<BookableService> all = ctx.settings.services();
        int start = Math.min(Math.max(0, from), Math.max(0, all.size() - 1));
        boolean more = all.size() - start > PAGE + 1;
        List<Row> rows = new ArrayList<>(all.subList(start, more ? start + PAGE : all.size()).stream()
                .map(s -> new Row(new Request(s.id(), when, professional).id(), s.name(),
                        CalendarText.duration(s.duration()) + " · " + CalendarText.price(s.priceEur())))
                .toList());
        if (more) {
            rows.add(new Row(new ShowServices(start + PAGE).id(), "Más servicios",
                    (all.size() - start - PAGE) + " más"));
        }
        String body = (when.isEmpty() ? "Elige el servicio y te enseño los huecos libres."
                : "Elige el servicio y te busco hueco" + wish(when, true, false) + ".")
                + (professional == null ? "" : " Con " + name(ctx, professional) + ".");
        return reply(ctx, BookingStep.SERVICIOS, BookingAction.RESERVAR, null,
                new ListMenu(body, "Ver servicios", "Servicios", rows));
    }

    private Reply mine(Ctx ctx) {
        List<Appointment> upcoming = agenda.upcoming(ctx.business.id(), ctx.customer, ctx.now);
        if (upcoming.isEmpty()) {
            return reply(ctx, BookingStep.MIS_CITAS, null, null, new Buttons(
                    "No tengo ninguna cita pendiente a nombre de este número.",
                    List.of(new Button(new ShowServices().id(), "Pedir cita"))));
        }
        if (upcoming.size() == 1) {
            return detail(ctx, upcoming.getFirst());
        }
        List<Row> rows = upcoming.stream().limit(OutgoingMessage.ListMenu.MAX_ROWS)
                .map(a -> new Row(new Detail(a.id()).id(),
                        CalendarText.shortDate(ctx.slots.localDate(a.interval().start())) + ", "
                                + CalendarText.time(ctx.slots.localTime(a.interval().start())),
                        serviceName(ctx, a.service())))
                .toList();
        return reply(ctx, BookingStep.MIS_CITAS, null, null, new ListMenu(
                "Tus citas pendientes. Elige una para cambiarla o cancelarla:", "Ver citas", "Citas pendientes", rows));
    }

    private Reply detail(Ctx ctx, Appointment appointment) {
        String body = "Tu cita: " + serviceName(ctx, appointment.service()) + ", " + when(ctx, appointment.interval()) + ".";
        return reply(ctx, BookingStep.DETALLE, null, appointment.service(), new Buttons(body, List.of(
                new Button(new StartChange(appointment.id()).id(), "Cambiar"),
                new Button(new StartCancel(appointment.id()).id(), "Cancelar cita"))));
    }

    /**
     * Días con hueco desde from: hasta 9 y «Más días». change: la cita que se mueve, o null al reservar.
     * professional: el que pidió el cliente, o null (cualquiera; al cambiar, el de la cita).
     */
    private Reply days(Ctx ctx, BookableService service, Appointment change, LocalDate from, String headline,
            String professional) {
        BookingAction action = change == null ? BookingAction.RESERVAR : BookingAction.CAMBIAR;
        LocalDate first = from.isBefore(ctx.slots.today(ctx.now)) ? ctx.slots.today(ctx.now) : from;
        LocalDate last = ctx.slots.lastDay(ctx.now);
        List<LocalDate> available = new ArrayList<>();
        List<Interval> firstSlots = new ArrayList<>();
        if (!first.isAfter(last)) {
            Map<String, List<BusyInterval>> busy = busy(ctx, candidates(ctx, change, professional), first, last);
            for (LocalDate day = first; !day.isAfter(last) && available.size() <= PAGE; day = day.plusDays(1)) {
                List<Interval> free = freeSlots(ctx, day, service, change, busy);
                if (!free.isEmpty()) {
                    available.add(day);
                    firstSlots.add(free.getFirst());
                }
            }
        }
        if (available.isEmpty()) {
            return reply(ctx, BookingStep.SIN_HUECOS, action, service.id(), new Text(prefix(headline)
                    + "Ahora mismo no queda ningún hueco libre para " + service.name() + " en los próximos "
                    + ctx.settings.horizonDays() + " días. Si quieres, pregúntanos por aquí y te contestan desde "
                    + ctx.business.name() + "."));
        }
        List<Row> rows = new ArrayList<>();
        for (int i = 0; i < Math.min(PAGE, available.size()); i++) {
            LocalDate day = available.get(i);
            rows.add(new Row(change == null ? new Hours(service.id(), day, null, professional).id()
                    : new ChangeHours(change.id(), day, null).id(),
                    CalendarText.dayTitle(day), "Desde las " + CalendarText.time(ctx.slots.localTime(firstSlots.get(i).start()))));
        }
        if (available.size() > PAGE) {
            LocalDate next = available.get(PAGE);
            rows.add(new Row(change == null ? new Days(service.id(), next, professional).id() : new ChangeDays(change.id(), next).id(),
                    "Más días", "Desde el " + CalendarText.dayMonth(next)));
        }
        String body = change == null
                ? serviceLine(service) + withRequested(ctx, professional) + ". ¿Qué día te viene bien?"
                : "Vamos a cambiar tu cita del " + whenShort(ctx, change.interval()) + ". ¿Qué día te viene mejor?";
        return reply(ctx, BookingStep.DIAS, action, service.id(),
                new ListMenu(prefix(headline) + body, "Ver días", "Días con hueco", rows));
    }

    /** Horas libres de un día desde fromTime (null: todas): hasta 9 y «Más horas». */
    private Reply hours(Ctx ctx, BookableService service, Appointment change, LocalDate date, LocalTime fromTime,
            String headline, String professional) {
        BookingAction action = change == null ? BookingAction.RESERVAR : BookingAction.CAMBIAR;
        if (!ctx.slots.withinHorizon(date, ctx.now)) {
            return days(ctx, service, change, ctx.slots.today(ctx.now), "Ese día ya no se puede elegir.", professional);
        }
        List<Interval> free = freeSlots(ctx, date, service, change,
                busy(ctx, candidates(ctx, change, professional), date, date)).stream()
                .filter(slot -> fromTime == null || !ctx.slots.localTime(slot.start()).isBefore(fromTime))
                .toList();
        if (free.isEmpty()) {
            return days(ctx, service, change, ctx.slots.today(ctx.now),
                    joined(headline, "Ese día ya no quedan horas libres."), professional);
        }
        List<Row> rows = new ArrayList<>();
        for (Interval slot : free.subList(0, Math.min(PAGE, free.size()))) {
            LocalDateTime start = LocalDateTime.ofInstant(slot.start(), zone);
            rows.add(new Row(change == null ? new Hour(service.id(), start, professional).id()
                    : new ChangeHour(change.id(), start).id(),
                    CalendarText.time(start.toLocalTime()),
                    "Hasta las " + CalendarText.time(start.toLocalTime().plus(service.duration()))));
        }
        if (free.size() > PAGE) {
            LocalTime next = ctx.slots.localTime(free.get(PAGE).start());
            rows.add(new Row(change == null ? new Hours(service.id(), date, next, professional).id()
                    : new ChangeHours(change.id(), date, next).id(),
                    "Más horas", "Desde las " + CalendarText.time(next)));
        }
        String body = service.name() + withRequested(ctx, change == null ? professional : null) + ", "
                + CalendarText.dayMonth(date) + ". Elige la hora:";
        return reply(ctx, BookingStep.HORAS, action, service.id(),
                new ListMenu(prefix(headline) + body, "Ver horas", "Horas libres", rows));
    }

    // La frase en una línea (docs/agenda-citas.md, 13).

    /** Pide cita con algo concreto: sin pasar por el menú de «Pedir otra cita», aunque ya tenga alguna. */
    private Reply bookByText(Ctx ctx, BookingRequest request) {
        return Optional.ofNullable(request.service()).flatMap(ctx.settings::service)
                .map(s -> suggestBooking(ctx, s, request.when(), request.professional()))
                .orElseGet(() -> services(ctx, agenda.upcoming(ctx.business.id(), ctx.customer, ctx.now), request.when(),
                        request.professional(), 0));
    }

    private Reply suggestBooking(Ctx ctx, BookableService service, When when, String professional) {
        int upcoming = agenda.upcoming(ctx.business.id(), ctx.customer, ctx.now).size();
        if (upcoming >= ctx.settings.maxUpcoming()) {
            return limitUpcoming(ctx, upcoming);
        }
        return suggest(ctx, service, null, when, professional);
    }

    /** «Cámbiala al viernes a las 6»: con una sola cita pendiente, directo a los huecos para moverla. */
    private Reply changeByText(Ctx ctx, When when) {
        List<Appointment> upcoming = agenda.upcoming(ctx.business.id(), ctx.customer, ctx.now);
        if (upcoming.size() != 1) {
            return mine(ctx);
        }
        Appointment appointment = upcoming.getFirst();
        return ctx.settings.service(appointment.service())
                .map(s -> when.isEmpty() ? days(ctx, s, appointment, ctx.slots.today(ctx.now), null, null)
                        : suggest(ctx, s, appointment, when, null))
                .orElseGet(() -> detail(ctx, appointment));
    }

    /** «Cancela mi cita (del jueves)»: si así queda una sola, directo a «¿Cancelo tu cita?». */
    private Reply cancelByText(Ctx ctx, When when) {
        List<Appointment> candidates = agenda.upcoming(ctx.business.id(), ctx.customer, ctx.now).stream()
                .filter(a -> when.date() == null || ctx.slots.localDate(a.interval().start()).equals(when.date()))
                .toList();
        return candidates.size() == 1 ? proposeCancel(ctx, candidates.getFirst()) : mine(ctx);
    }

    /**
     * Los huecos de lo que pidió. Si la hora pedida está libre, el resumen directo (un toque). Si no, los dos huecos
     * más cerca de lo pedido en botones (de ese día y esa franja o, si no queda nada, los siguientes) y el menú
     * completo en el tercero. change: la cita que se mueve, o null al reservar.
     */
    private Reply suggest(Ctx ctx, BookableService service, Appointment change, When when, String professional) {
        LocalDate today = ctx.slots.today(ctx.now);
        LocalDate date = when.date();
        if (date != null && !ctx.slots.withinHorizon(date, ctx.now)) {
            return days(ctx, service, change, today, date.isBefore(today) ? "Ese día ya ha pasado."
                    : "Por WhatsApp solo puedo darte cita hasta el " + CalendarText.dayMonth(ctx.slots.lastDay(ctx.now)) + ".",
                    professional);
        }
        String intro = change == null ? "" : "Vamos a cambiar tu cita del " + whenShort(ctx, change.interval()) + ".\n\n";
        if (date == null) {
            return later(ctx, service, change, today, when, intro, null, professional);
        }
        List<Interval> free = freeSlots(ctx, date, service, change, busy(ctx, candidates(ctx, change, professional), date, date));
        boolean at = when.mode() == TimeMode.AT;
        if (at && free.stream().anyMatch(slot -> ctx.slots.localTime(slot.start()).equals(when.time()))) {
            return propose(ctx, service, change, date.atTime(when.time()), professional);
        }
        List<Interval> picks = pick(ctx, free, when, SUGGESTED);
        if (!picks.isEmpty()) {
            String day = service.name() + withRequested(ctx, change == null ? professional : null) + ", "
                    + CalendarText.dayMonth(date);
            String body = at ? day + ". A las " + CalendarText.time(when.time()) + " no tengo hueco; lo más cerca:"
                    : day + wish(when, false, false) + ". Elige la hora:";
            return offer(ctx, service, change, intro + body, picks, false, new Button(change == null
                    ? new Hours(service.id(), date, null, professional).id() : new ChangeHours(change.id(), date, null).id(),
                    "Otras horas"), professional);
        }
        String missing = closed(ctx, date) ? "El " + CalendarText.dayMonth(date) + " no abrimos."
                : "El " + CalendarText.dayMonth(date) + " no me queda hueco" + (at ? "" : wish(when, false, false)) + ".";
        return later(ctx, service, change, date.plusDays(1), when, intro, missing, professional);
    }

    /**
     * Los primeros huecos desde from que cuadran con la franja y la hora pedidas; con hora, el más cerca de cada
     * día, para elegir entre dos días. missing: lo que no había, o null si no pidió día.
     */
    private Reply later(Ctx ctx, BookableService service, Appointment change, LocalDate from, When when, String intro,
            String missing, String professional) {
        LocalDate today = ctx.slots.today(ctx.now);
        LocalDate last = ctx.slots.lastDay(ctx.now);
        List<Interval> picks = new ArrayList<>();
        if (!from.isAfter(last)) {
            Map<String, List<BusyInterval>> busy = busy(ctx, candidates(ctx, change, professional), from, last);
            for (LocalDate day = from; !day.isAfter(last) && picks.size() < SUGGESTED; day = day.plusDays(1)) {
                List<Interval> free = freeSlots(ctx, day, service, change, busy);
                picks.addAll(pick(ctx, free, when, when.time() == null ? SUGGESTED - picks.size() : 1));
            }
        }
        String wished = wish(when, false, true);
        if (picks.isEmpty()) {
            return days(ctx, service, change, today, missing != null ? missing
                    : "No me queda hueco" + wished + " en los próximos " + ctx.settings.horizonDays() + " días.",
                    professional);
        }
        String body = intro + (missing == null ? "" : missing + "\n\n") + serviceLine(service)
                + withRequested(ctx, change == null ? professional : null) + ". "
                + (missing == null ? "Lo primero que tengo" : "Lo siguiente que tengo") + wished + ":";
        return offer(ctx, service, change, body, picks, true, new Button(change == null
                ? new Days(service.id(), today, professional).id() : new ChangeDays(change.id(), today).id(), "Otro día"),
                professional);
    }

    /** Hasta max huecos que cuadran con lo pedido: los más cerca de la hora, los últimos del día o los primeros. */
    private List<Interval> pick(Ctx ctx, List<Interval> free, When when, int max) {
        Comparator<Interval> order = Comparator.comparing(Interval::start);
        if (when.time() != null) {
            order = Comparator.comparingLong((Interval slot) -> Math.abs(
                    Duration.between(when.time(), ctx.slots.localTime(slot.start())).toMinutes())).thenComparing(order);
        } else if (when.part() == DayPart.LATE) {
            order = order.reversed();
        }
        return free.stream().filter(slot -> fits(ctx, slot, when)).sorted(order).limit(max)
                .sorted(Comparator.comparing(Interval::start)).toList();
    }

    private static boolean fits(Ctx ctx, Interval slot, When when) {
        LocalTime start = ctx.slots.localTime(slot.start());
        boolean part = when.part() == null || switch (when.part()) {
            case MORNING -> start.isBefore(AFTERNOON_FROM);
            case AFTERNOON -> !start.isBefore(AFTERNOON_FROM);
            case LATE -> true;
        };
        boolean time = when.mode() == null || switch (when.mode()) {
            case AT -> true;
            case FROM -> !start.isBefore(when.time());
            case UNTIL -> start.isBefore(when.time());
        };
        return part && time;
    }

    /** Los huecos en botones (con el día si no es el que pidió) y el menú completo en el último. */
    private Reply offer(Ctx ctx, BookableService service, Appointment change, String body, List<Interval> picks,
            boolean withDay, Button more, String professional) {
        List<Button> buttons = new ArrayList<>();
        for (Interval slot : picks) {
            LocalDateTime start = LocalDateTime.ofInstant(slot.start(), zone);
            String time = CalendarText.time(start.toLocalTime());
            buttons.add(new Button(change == null ? new Hour(service.id(), start, professional).id()
                    : new ChangeHour(change.id(), start).id(),
                    withDay ? CalendarText.dayShort(start.toLocalDate()) + ", " + time : time));
        }
        buttons.add(more);
        return reply(ctx, BookingStep.SUGERENCIA, change == null ? BookingAction.RESERVAR : BookingAction.CAMBIAR,
                service.id(), new Buttons(body, buttons));
    }

    private static boolean closed(Ctx ctx, LocalDate date) {
        return ctx.settings.hoursOn(date.getDayOfWeek()).isEmpty() || ctx.settings.closedDates().contains(date);
    }

    /** « el jueves 22 de octubre por la tarde», « a las 17:00»… near: «cerca de las» en vez de «a las». */
    private static String wish(When when, boolean withDate, boolean near) {
        StringBuilder text = new StringBuilder();
        if (withDate && when.date() != null) {
            text.append(" el ").append(CalendarText.dayMonth(when.date()));
        }
        if (when.part() != null && when.mode() != TimeMode.AT) {
            text.append(switch (when.part()) {
                case MORNING -> " por la mañana";
                case AFTERNOON -> " por la tarde";
                case LATE -> " a última hora";
            });
        }
        if (when.time() != null) {
            text.append(switch (when.mode()) {
                case AT -> near ? " cerca de las " : " a las ";
                case FROM -> " desde las ";
                case UNTIL -> " antes de las ";
            }).append(CalendarText.time(when.time()));
        }
        return text.toString();
    }

    // Propuestas: lo que el cliente confirmará con un botón.

    /** La hora elegida: si sigue libre ahora mismo, se guarda la propuesta y se manda el resumen. */
    private Reply propose(Ctx ctx, BookableService service, Appointment change, LocalDateTime start, String professional) {
        if (!ctx.slots.withinHorizon(start.toLocalDate(), ctx.now)) {
            return days(ctx, service, change, ctx.slots.today(ctx.now), "Esa fecha ya no se puede elegir.", professional);
        }
        Optional<Interval> slot = freeSlotAt(ctx, start, service, change,
                busy(ctx, candidates(ctx, change, professional), start.toLocalDate(), start.toLocalDate()));
        if (slot.isEmpty()) {
            Reply alternatives = hours(ctx, service, change, start.toLocalDate(), null, "Esa hora ya no está libre.",
                    professional);
            record(ctx, BookingStep.HUECO_OCUPADO, change == null ? BookingAction.RESERVAR : BookingAction.CAMBIAR,
                    service.id(), null);
            return alternatives;
        }
        if (change == null) {
            List<Appointment> upcoming = agenda.upcoming(ctx.business.id(), ctx.customer, ctx.now);
            if (upcoming.size() >= ctx.settings.maxUpcoming()) {
                return limitUpcoming(ctx, upcoming.size());
            }
        }
        Proposal proposal = new Proposal(newId(), ctx.business.id(), ctx.customer.pseudonym(),
                change == null ? Proposal.Kind.BOOK : Proposal.Kind.RESCHEDULE, service.id(), slot.get(),
                change == null ? null : change.id(), ctx.now, ctx.now.plus(ctx.settings.proposalTtl()),
                Proposal.State.PROPOSED, null, change == null ? professional : null);
        proposals.create(proposal);
        return reply(ctx, BookingStep.PROPUESTA, actionOf(proposal), service.id(), summary(ctx, proposal, change, ""));
    }

    private Reply proposeCancel(Ctx ctx, Appointment appointment) {
        Proposal proposal = new Proposal(newId(), ctx.business.id(), ctx.customer.pseudonym(), Proposal.Kind.CANCEL,
                appointment.service(), appointment.interval(), appointment.id(), ctx.now,
                ctx.now.plus(ctx.settings.proposalTtl()), Proposal.State.PROPOSED, null);
        proposals.create(proposal);
        return reply(ctx, BookingStep.PROPUESTA, BookingAction.CANCELAR, appointment.service(),
                summary(ctx, proposal, appointment, ""));
    }

    /** El resumen con sus botones. original: la cita que se cambia o se cancela. */
    private Buttons summary(Ctx ctx, Proposal proposal, Appointment original, String headline) {
        String serviceName = serviceName(ctx, proposal.service());
        Optional<BookableService> service = ctx.settings.service(proposal.service());
        String serviceLine = service.map(BookingService::serviceLine).orElse(serviceName);
        LocalDate day = ctx.slots.localDate(proposal.interval().start());
        return switch (proposal.kind()) {
            case BOOK -> new Buttons(headline + serviceLine + "\n" + CalendarText.capitalize(when(ctx, proposal.interval()))
                    + withRequested(ctx, proposal.professional())
                    + "\n" + ctx.business.name() + ", " + ctx.settings.address() + "\n\n¿Te la reservo?", List.of(
                    new Button(new Confirm(proposal.id()).id(), "Reservar"),
                    new Button(new Hours(proposal.service(), day, null, proposal.professional()).id(), "Otra hora"),
                    new Button(new Discard(proposal.id()).id(), "No, gracias")));
            case RESCHEDULE -> new Buttons(headline + "Cambio tu cita:\n\nAntes: " + when(ctx, original.interval())
                    + "\nAhora: " + when(ctx, proposal.interval()) + "\n" + serviceLine + "\n\n¿La cambio?", List.of(
                    new Button(new Confirm(proposal.id()).id(), "Cambiar"),
                    new Button(new ChangeHours(original.id(), day, null).id(), "Otra hora"),
                    new Button(new Discard(proposal.id()).id(), "No, déjala")));
            case CANCEL -> new Buttons(headline + "¿Cancelo tu cita?\n\n" + serviceName + "\n"
                    + CalendarText.capitalize(when(ctx, proposal.interval())), List.of(
                    new Button(new Confirm(proposal.id()).id(), "Sí, cancélala"),
                    new Button(new Discard(proposal.id()).id(), "No, déjala")));
        };
    }

    /** «Sí» escrito: nunca ejecuta; si tiene una propuesta abierta, le vuelve a dar los botones. */
    private Optional<Reply> resendLatest(Ctx ctx) {
        Optional<Proposal> open = proposals.latestFor(ctx.business.id(), ctx.customer.pseudonym())
                .flatMap(proposals::find)
                .filter(p -> mine(ctx, p) && p.state() == Proposal.State.PROPOSED && !p.expiredAt(ctx.now));
        if (open.isEmpty()) {
            return Optional.empty();
        }
        Proposal proposal = open.get();
        Appointment original = null;
        if (proposal.kind() != Proposal.Kind.BOOK) {
            Optional<Appointment> own = own(ctx, proposal.appointment());
            if (own.isEmpty()) {
                return Optional.empty();
            }
            original = own.get();
        }
        String button = switch (proposal.kind()) {
            case BOOK -> "Reservar";
            case RESCHEDULE -> "Cambiar";
            case CANCEL -> "Sí, cancélala";
        };
        return Optional.of(reply(ctx, BookingStep.REENVIO, actionOf(proposal), proposal.service(),
                summary(ctx, proposal, original, "Para confirmarla, pulsa «" + button + "» aquí debajo.\n\n")));
    }

    // La pulsación con efecto.

    private Reply confirm(Ctx ctx, String proposalId) {
        Optional<Proposal> found = proposals.find(proposalId).filter(p -> mine(ctx, p));
        if (found.isEmpty()) {
            return invalid(ctx, null);
        }
        Claim claim = proposals.claim(proposalId, ctx.now, ctx.now.plus(LEASE));
        return switch (claim) {
            case Claim.Missing m -> invalid(ctx, null);
            case Claim.NotClaimable n when n.current().state() == Proposal.State.PROPOSED ->
                    expired(ctx, n.current(), "Esa propuesta ha caducado.");
            // Dijo que no y luego pulsa «Reservar»: se le explica y se le dan las horas otra vez.
            case Claim.NotClaimable n when n.current().state() == Proposal.State.DISCARDED ->
                    expired(ctx, n.current(), "Esa propuesta ya no vale.");
            case Claim.NotClaimable n -> {
                // Otra pulsación la está ejecutando o ya la cerró (hecha, ocupada, rechazada o sin verificar) y ya
                // contestó: un solo efecto y un solo mensaje.
                record(ctx, BookingStep.DUPLICADA, actionOf(n.current()), n.current().service(), null);
                yield new Reply(null);
            }
            case Claim.Claimed c -> execute(ctx, c.proposal());
        };
    }

    private Reply execute(Ctx ctx, Proposal proposal) {
        BookingAction action = actionOf(proposal);
        Optional<BookableService> service = ctx.settings.service(proposal.service());
        boolean sameService = service.isPresent() && (proposal.kind() == Proposal.Kind.CANCEL
                || ctx.settings.occupies(service.get()).equals(Duration.between(proposal.interval().start(), proposal.interval().end())));
        if (!sameService) {
            // La ficha cambió mientras tanto: la propuesta ya no es la que se ofreció.
            proposals.transition(proposal.id(), Proposal.State.IN_PROGRESS, Proposal.State.REJECTED);
            record(ctx, BookingStep.CADUCADA, action, proposal.service(), null);
            return new Reply(new Text("Esa propuesta ya no vale. Escribe «cita» para empezar de nuevo."));
        }
        if (!proposal.interval().start().isAfter(ctx.now)) {
            proposals.transition(proposal.id(), Proposal.State.IN_PROGRESS, Proposal.State.REJECTED);
            return expired(ctx, proposal, "Esa propuesta ha caducado.");
        }
        if (proposal.kind() == Proposal.Kind.BOOK) {
            List<Appointment> upcoming = agenda.upcoming(ctx.business.id(), ctx.customer, ctx.now);
            boolean alreadyBooked = upcoming.stream().anyMatch(a -> a.id().equals(proposal.id()));
            if (!alreadyBooked && upcoming.size() >= ctx.settings.maxUpcoming()) {
                proposals.transition(proposal.id(), Proposal.State.IN_PROGRESS, Proposal.State.REJECTED);
                return limitUpcoming(ctx, upcoming.size());
            }
        }
        // Cancelar no cuenta: libera un hueco, y cada cancelación sale de una reserva que ya contó.
        if (proposal.kind() != Proposal.Kind.CANCEL && !takeDailyAction(ctx, proposal)) {
            proposals.transition(proposal.id(), Proposal.State.IN_PROGRESS, Proposal.State.REJECTED);
            return reply(ctx, BookingStep.LIMITE_ACCIONES, action, proposal.service(), new Text(
                    "Por hoy ya has hecho " + ctx.settings.maxActionsPerDay() + " reservas o cambios por WhatsApp,"
                            + " que es el máximo. Si necesitas algo más, escríbenos y te contestan desde "
                            + ctx.business.name() + "."));
        }
        return switch (proposal.kind()) {
            case BOOK -> book(ctx, proposal, service.get());
            case RESCHEDULE -> switch (agenda.reschedule(proposal.id(), ctx.business.id(), proposal.appointment(),
                    proposal.interval(), ctx.customer)) {
                case RescheduleResult.Taken t -> taken(ctx, proposal, service.get(),
                        own(ctx, proposal.appointment()).orElse(null));
                case RescheduleResult.NotFound n -> rejected(ctx, proposal);
                case RescheduleResult.Moved m -> verify(ctx, proposal, proposal.appointment(), Appointment.Status.CONFIRMED);
            };
            case CANCEL -> switch (agenda.cancel(proposal.id(), ctx.business.id(), proposal.appointment(), ctx.customer)) {
                case CancelResult.NotFound n -> rejected(ctx, proposal);
                case CancelResult.Cancelled c -> verify(ctx, proposal, proposal.appointment(), Appointment.Status.CANCELLED);
            };
        };
    }

    /**
     * Reserva con el profesional que pidió el cliente o, si le vale cualquiera, con el primero libre por orden de
     * la ficha. La clave es la de la propuesta: repetirla devuelve la misma cita, se pruebe con quien se pruebe.
     */
    private Reply book(Ctx ctx, Proposal proposal, BookableService service) {
        for (String professional : candidates(ctx, null, proposal.professional())) {
            BookResult result = agenda.book(proposal.id(), ctx.business.id(), professional, proposal.service(),
                    proposal.interval(), ctx.customer);
            if (result instanceof BookResult.Booked) {
                return verify(ctx, proposal, proposal.id(), Appointment.Status.CONFIRMED);
            }
        }
        return taken(ctx, proposal, service, null);
    }

    /** Relectura (I4): solo si la cita está como debe se dice «Hecho». */
    private Reply verify(Ctx ctx, Proposal proposal, String appointmentId, Appointment.Status expected) {
        Optional<Appointment> reread = agenda.find(ctx.business.id(), appointmentId);
        boolean ok = reread.filter(a -> a.id().equals(appointmentId)
                && a.business().equals(ctx.business.id())
                && a.owner().equals(ctx.customer.pseudonym())
                && a.byAssistant()
                && a.status() == expected
                && a.service().equals(proposal.service())
                && (proposal.kind() == Proposal.Kind.CANCEL
                        || (ctx.settings.professional(a.professional()).isPresent()
                                && (proposal.professional() == null || proposal.professional().equals(a.professional()))
                                && a.interval().equals(proposal.interval()))))
                .isPresent();
        BookingAction action = actionOf(proposal);
        if (!ok) {
            proposals.transition(proposal.id(), Proposal.State.IN_PROGRESS, Proposal.State.UNVERIFIED);
            // Al cliente se le dice que se lo confirma el negocio: queda en su panel, para que un negocio sin app pueda
            // escribirle (21/11/2026). Una demo por contacto no tiene panel.
            boolean inPanel = PanelQuestions.registerIfPanel(questions, ctx.business, ctx.customer.pseudonym(),
                    ctx.customer.phone(), clock.instant());
            notifier.notify(ctx.business, new BusinessNotice.BookingUnverified(ctx.customer.pseudonym(), inPanel));
            String what = switch (proposal.kind()) {
                case BOOK -> "reservada";
                case RESCHEDULE -> "cambiada";
                case CANCEL -> "cancelada";
            };
            return reply(ctx, BookingStep.SIN_VERIFICAR, action, proposal.service(), new Text(
                    "No he podido comprobar que tu cita haya quedado " + what + ". Te escriben desde "
                            + ctx.business.name() + " en cuanto puedan."));
        }
        proposals.transition(proposal.id(), Proposal.State.IN_PROGRESS, Proposal.State.DONE);
        Appointment appointment = reread.get();
        Integer lead = proposal.kind() == Proposal.Kind.CANCEL ? null
                : (int) Math.min(MAX_LEAD_MINUTES, Duration.between(ctx.now, appointment.interval().start()).toMinutes());
        String serviceName = serviceName(ctx, proposal.service());
        String with = ctx.settings.withProfessional(appointment.professional());
        String text = switch (proposal.kind()) {
            case BOOK -> "¡Listo! Te esperamos:\n\n" + serviceName + " ("
                    + CalendarText.price(ctx.settings.service(proposal.service()).orElseThrow().priceEur()) + ")\n"
                    + CalendarText.capitalize(when(ctx, appointment.interval())) + with + "\n" + ctx.settings.address()
                    + "\n\nSi te surge algo, escríbeme por ejemplo «cámbiala al martes a las 6» o «cancélala».";
            case RESCHEDULE -> "¡Listo! Tu cita pasa al " + when(ctx, appointment.interval()) + with + " (" + serviceName
                    + "). Te esperamos.";
            case CANCEL -> "Cancelada tu cita del " + when(ctx, appointment.interval()) + "."
                    + " Cuando quieras otra, dime día y hora.";
        };
        record(ctx, BookingStep.HECHA, action, proposal.service(), lead);
        notifier.notify(ctx.business, new BusinessNotice.AppointmentChanged(ctx.customer.pseudonym(), switch (proposal.kind()) {
            case BOOK -> BusinessNotice.AppointmentChanged.Change.NUEVA;
            case RESCHEDULE -> BusinessNotice.AppointmentChanged.Change.CAMBIADA;
            case CANCEL -> BusinessNotice.AppointmentChanged.Change.CANCELADA;
        }, CalendarText.capitalize(when(ctx, appointment.interval())), serviceName,
                ctx.settings.professional(appointment.professional()).flatMap(Professional::displayName).orElse(null)));
        // Con recordatorios y sin respuesta suya todavía, el permiso se pide en el mismo mensaje (docs/recordatorios.md).
        if (proposal.kind() == Proposal.Kind.BOOK && ctx.settings.reminders() != null
                && consents.consent(ctx.business.id(), ctx.customer.pseudonym()).isEmpty()) {
            return new Reply(new Buttons(text + "\n\n" + CONSENT_QUESTION, List.of(
                    new Button(new ReminderAnswer(true).id(), "Sí, recuérdamelo"),
                    new Button(new ReminderAnswer(false).id(), "No hace falta"))));
        }
        return new Reply(new Text(text));
    }

    /** «Allí estaré» en el recordatorio: se agradece y se apunta (cita v3, paso asiste). */
    private Reply attend(Ctx ctx, Appointment appointment) {
        return reply(ctx, BookingStep.ASISTE, null, appointment.service(),
                new Text("Gracias. Te esperamos el " + when(ctx, appointment.interval()) + "."));
    }

    /** La respuesta al permiso de los recordatorios (o BAJA): se guarda con la versión del texto y la hora. */
    private Reply consent(Ctx ctx, boolean yes, String text) {
        consents.record(ctx.business.id(), ctx.customer.pseudonym(), new ReminderConsent(yes, CONSENT_TEXT_VERSION, ctx.now));
        return reply(ctx, BookingStep.PERMISO, null, null, new Text(text));
    }

    private Reply taken(Ctx ctx, Proposal proposal, BookableService service, Appointment change) {
        proposals.transition(proposal.id(), Proposal.State.IN_PROGRESS, Proposal.State.TAKEN);
        record(ctx, BookingStep.HUECO_OCUPADO, actionOf(proposal), proposal.service(), null);
        if (proposal.kind() == Proposal.Kind.RESCHEDULE && change == null) {
            return invalid(ctx, BookingAction.CAMBIAR);
        }
        return hours(ctx, service, change, ctx.slots.localDate(proposal.interval().start()), null,
                "Esa hora se acaba de ocupar.", proposal.professional());
    }

    private Reply rejected(Ctx ctx, Proposal proposal) {
        proposals.transition(proposal.id(), Proposal.State.IN_PROGRESS, Proposal.State.REJECTED);
        return invalid(ctx, actionOf(proposal));
    }

    /** Caducada o ya cerrada: las horas de ese día otra vez (o volver a empezar, si era cancelar). */
    private Reply expired(Ctx ctx, Proposal proposal, String headline) {
        record(ctx, BookingStep.CADUCADA, actionOf(proposal), proposal.service(), null);
        Optional<BookableService> service = ctx.settings.service(proposal.service());
        LocalDate day = ctx.slots.localDate(proposal.interval().start());
        return switch (proposal.kind()) {
            case BOOK -> service.map(s -> hours(ctx, s, null, day, null, headline, proposal.professional()))
                    .orElseGet(() -> new Reply(new Text(headline + " Escribe «cita» para empezar de nuevo.")));
            case RESCHEDULE -> own(ctx, proposal.appointment()).flatMap(a -> withService(ctx, a))
                    .map(a -> hours(ctx, a.service(), a.appointment(), day, null, headline, null))
                    .orElseGet(() -> new Reply(new Text(headline + " Escribe «cita» para empezar de nuevo.")));
            case CANCEL -> new Reply(new Text(headline + " Si aún quieres cancelar, escribe «cita»."));
        };
    }

    private Reply discard(Ctx ctx, String proposalId) {
        Optional<Proposal> found = proposals.find(proposalId).filter(p -> mine(ctx, p));
        if (found.isEmpty()) {
            return invalid(ctx, null);
        }
        Proposal proposal = found.get();
        if (!proposals.transition(proposalId, Proposal.State.PROPOSED, Proposal.State.DISCARDED)) {
            record(ctx, BookingStep.DUPLICADA, actionOf(proposal), proposal.service(), null);
            return new Reply(null);
        }
        String text = switch (proposal.kind()) {
            case BOOK -> "Vale, no reservo nada. Si cambias de idea, escribe «cita».";
            case RESCHEDULE -> "Vale, tu cita sigue como estaba.";
            case CANCEL -> "Vale, tu cita sigue en pie.";
        };
        return reply(ctx, BookingStep.DESCARTADA, actionOf(proposal), proposal.service(), new Text(text));
    }

    // Topes y respuestas comunes.

    /**
     * Tope de reservas y cambios por contacto y día. La marca por propuesta hace que repetir la misma (tras un
     * corte) no cuente dos veces.
     */
    private boolean takeDailyAction(Ctx ctx, Proposal proposal) {
        if (!usage.markOnce("cita-accion:" + proposal.id())) {
            return true;
        }
        LocalDate today = ctx.slots.today(ctx.now);
        for (int n = 1; n <= ctx.settings.maxActionsPerDay(); n++) {
            if (usage.markOnce("cita-acciones:%s:%s:%s:%d".formatted(ctx.business.id().value(),
                    ctx.customer.pseudonym().value(), today, n))) {
                return true;
            }
        }
        return false;
    }

    private Reply limitUpcoming(Ctx ctx, int upcoming) {
        return reply(ctx, BookingStep.LIMITE_CITAS, BookingAction.RESERVAR, null, new Buttons(
                "Ya tienes " + upcoming + (upcoming == 1 ? " cita pendiente" : " citas pendientes")
                        + ", que es el máximo por WhatsApp. Si quieres otra, cambia o cancela una de ellas.",
                List.of(new Button(new ShowMine().id(), "Ver mis citas"))));
    }

    private Reply invalid(Ctx ctx, BookingAction action) {
        return reply(ctx, BookingStep.NO_VALIDA, action, null,
                new Text("Esa opción ya no vale. Escribe «cita» para empezar de nuevo."));
    }

    // Utilidades.

    private Optional<Ctx> context(Business business, AgendaCustomer customer, String messageRef, BookingEntry entry) {
        return business.agendaSettings().map(settings -> new Ctx(business, settings, new SlotCalculator(settings, zone),
                customer, messageRef, entry, clock.instant(), null));
    }

    private Optional<BookableService> service(Ctx ctx, String id) {
        return ctx.settings.service(id);
    }

    /** Solo las citas pendientes de este contacto: así una cita ajena o pasada es igual que una que no existe. */
    private Optional<Appointment> own(Ctx ctx, String appointmentId) {
        return agenda.upcoming(ctx.business.id(), ctx.customer, ctx.now).stream()
                .filter(a -> a.id().equals(appointmentId))
                .findFirst();
    }

    private Optional<OwnWithService> withService(Ctx ctx, Appointment appointment) {
        return ctx.settings.service(appointment.service()).map(s -> new OwnWithService(appointment, s));
    }

    private static boolean mine(Ctx ctx, Proposal proposal) {
        return proposal.business().equals(ctx.business.id()) && proposal.contact().equals(ctx.customer.pseudonym());
    }

    /** Quién puede atender: el de la cita que se mueve, el que pidió el cliente o, si no, cualquiera, por orden. */
    private static List<String> candidates(Ctx ctx, Appointment change, String professional) {
        if (change != null) {
            return List.of(change.professional());
        }
        if (professional != null) {
            return List.of(professional);
        }
        return ctx.settings.professionalIds();
    }

    /** Un id de profesional que viene en una pulsación solo vale si está en la ficha; si no, como si no viniera. */
    private static String known(Ctx ctx, String professional) {
        return professional != null && ctx.settings.professional(professional).isPresent() ? professional : null;
    }

    /** Lo ocupado de cada candidato en esos días. */
    private Map<String, List<BusyInterval>> busy(Ctx ctx, List<String> candidates, LocalDate from, LocalDate to) {
        Map<String, List<BusyInterval>> busy = new LinkedHashMap<>();
        for (String professional : candidates) {
            busy.put(professional, agenda.busy(ctx.business.id(), professional, ctx.slots.span(from, to)));
        }
        return busy;
    }

    /** Los huecos de ese día libres para alguno de los candidatos, sin repetir y por orden. */
    private List<Interval> freeSlots(Ctx ctx, LocalDate date, BookableService service, Appointment change,
            Map<String, List<BusyInterval>> busy) {
        TreeMap<Instant, Interval> union = new TreeMap<>();
        for (List<BusyInterval> taken : busy.values()) {
            for (Interval slot : ctx.slots.freeSlots(date, service, taken, change == null ? null : change.id(), ctx.now)) {
                union.putIfAbsent(slot.start(), slot);
            }
        }
        return List.copyOf(union.values());
    }

    /** El hueco que empieza a esa hora, si algún candidato lo tiene libre ahora mismo. */
    private Optional<Interval> freeSlotAt(Ctx ctx, LocalDateTime start, BookableService service, Appointment change,
            Map<String, List<BusyInterval>> busy) {
        for (List<BusyInterval> taken : busy.values()) {
            Optional<Interval> slot = ctx.slots.freeSlotAt(start, service, taken, change == null ? null : change.id(), ctx.now);
            if (slot.isPresent()) {
                return slot;
            }
        }
        return Optional.empty();
    }

    /** « con Marc» si el cliente pidió a alguien (y el negocio tiene más de uno); si no, nada. */
    private static String withRequested(Ctx ctx, String professional) {
        return professional == null ? "" : ctx.settings.withProfessional(professional);
    }

    private static String name(Ctx ctx, String professional) {
        return ctx.settings.professional(professional).flatMap(Professional::displayName).orElse(professional);
    }

    private String when(Ctx ctx, Interval interval) {
        return CalendarText.longDate(ctx.slots.localDate(interval.start()), ctx.slots.today(ctx.now)) + ", a las "
                + CalendarText.time(ctx.slots.localTime(interval.start()));
    }

    private String whenShort(Ctx ctx, Interval interval) {
        return CalendarText.dayMonth(ctx.slots.localDate(interval.start())) + ", a las "
                + CalendarText.time(ctx.slots.localTime(interval.start()));
    }

    /** «Barba (15 min, 10 €)». */
    private static String serviceLine(BookableService service) {
        return service.name() + " (" + CalendarText.duration(service.duration()) + ", " + CalendarText.price(service.priceEur())
                + ")";
    }

    private static String serviceName(Ctx ctx, String serviceId) {
        return ctx.settings.service(serviceId).map(BookableService::name).orElse("Tu cita");
    }

    private static BookingAction actionOf(Proposal proposal) {
        return switch (proposal.kind()) {
            case BOOK -> BookingAction.RESERVAR;
            case RESCHEDULE -> BookingAction.CAMBIAR;
            case CANCEL -> BookingAction.CANCELAR;
        };
    }

    private static String prefix(String headline) {
        return headline == null ? "" : headline + "\n\n";
    }

    private static String joined(String first, String second) {
        return first == null ? second : first + " " + second;
    }

    private Reply reply(Ctx ctx, BookingStep step, BookingAction action, String service, OutgoingMessage message) {
        record(ctx, step, action, service, null);
        return new Reply(message);
    }

    private void record(Ctx ctx, BookingStep step, BookingAction action, String service, Integer leadMinutes) {
        telemetry.record(new Booking(ctx.business.id(), ctx.customer.pseudonym(), ctx.ref, step, action, service,
                ctx.entry, leadMinutes, ctx.understood));
    }

    /** 128 bits aleatorios en base64url: 22 caracteres. */
    private String newId() {
        byte[] bytes = new byte[16];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Lo que se sabe del mensaje que se atiende. understood: qué entendió de su frase, o null si no es un texto. */
    private record Ctx(Business business, AgendaSettings settings, SlotCalculator slots, AgendaCustomer customer,
            String ref, BookingEntry entry, Instant now, BookingUnderstood understood) {

        Ctx understanding(BookingRequest request) {
            return new Ctx(business, settings, slots, customer, ref, entry, now, new BookingUnderstood(
                    request.service() != null, request.when().date() != null,
                    request.when().time() != null || request.when().part() != null));
        }
    }

    private record OwnWithService(Appointment appointment, BookableService service) {
    }
}
