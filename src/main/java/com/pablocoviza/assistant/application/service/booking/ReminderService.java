package com.pablocoviza.assistant.application.service.booking;

import com.pablocoviza.assistant.application.port.out.AgendaPort;
import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.port.out.BusinessRepository;
import com.pablocoviza.assistant.application.port.out.ConsentRepository;
import com.pablocoviza.assistant.application.port.out.ContactActivityRepository;
import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.application.port.out.WhatsAppSendException;
import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.application.service.SafeErrors;
import com.pablocoviza.assistant.application.service.booking.BookingChoice.Attend;
import com.pablocoviza.assistant.application.service.booking.BookingChoice.StartCancel;
import com.pablocoviza.assistant.application.service.booking.BookingChoice.StartChange;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Reminder;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.ReminderResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.ReminderVia;
import com.pablocoviza.assistant.domain.agenda.AgendaSettings;
import com.pablocoviza.assistant.domain.agenda.Appointment;
import com.pablocoviza.assistant.domain.agenda.AppointmentContact;
import com.pablocoviza.assistant.domain.agenda.ReminderSettings;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.OutgoingMessage.Button;
import com.pablocoviza.assistant.domain.model.OutgoingMessage.Buttons;
import com.pablocoviza.assistant.domain.model.ReminderConsent;
import com.pablocoviza.assistant.domain.model.TemplateMessage;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Los recordatorios de cita (docs/recordatorios.md): en cada tick se miran las citas que empiezan en las próximas
 * 36 horas y se manda el recordatorio de las que toca, una sola vez cada una (clave de idempotencia por cita y
 * día, con markOnce antes de enviar: antes un recordatorio perdido que uno repetido). Va como mensaje libre con
 * botones si el cliente escribió en las últimas 24 h (mensaje de servicio) y, si no, con la plantilla de utilidad
 * del negocio. Nunca registra teléfonos ni ids de citas.
 */
public class ReminderService {

    /** Hasta dónde se miran las citas en cada tick: el día siguiente entero, con margen. */
    static final Duration LOOKAHEAD = Duration.ofHours(36);
    private static final int MAX_LEAD_MINUTES = 99_999;
    private static final Logger log = LoggerFactory.getLogger(ReminderService.class);

    private final AgendaPort agenda;
    private final BusinessRepository businesses;
    private final ConsentRepository consents;
    private final ContactActivityRepository activity;
    private final UsageRepository usage;
    private final WhatsAppSender sender;
    private final AttentionTelemetry telemetry;
    private final Clock clock;
    private final ZoneId zone;
    private final Duration window;

    /** Lo que ha hecho un tick: cuántos recordatorios ha mandado y cuántos envíos han fallado. */
    public record Result(int sent, int failed) {
    }

    /** window: lo que dura la ventana de respuesta de WhatsApp con su margen (ReplySettings.window). */
    public ReminderService(AgendaPort agenda, BusinessRepository businesses, ConsentRepository consents,
            ContactActivityRepository activity, UsageRepository usage, WhatsAppSender sender, AttentionTelemetry telemetry,
            Clock clock, ZoneId zone, Duration window) {
        this.agenda = agenda;
        this.businesses = businesses;
        this.consents = consents;
        this.activity = activity;
        this.usage = usage;
        this.sender = sender;
        this.telemetry = telemetry;
        this.clock = clock;
        this.zone = zone;
        this.window = window;
    }

    /**
     * Cada cita va por su cuenta: si algo falla en una (Firestore, sobre todo), se anota y se sigue con las demás. Lo
     * que falla antes de la marca no se pierde: sin marca, el siguiente tick (diez minutos) la vuelve a intentar.
     */
    public Result tick() {
        Instant now = clock.instant();
        int sent = 0;
        int failed = 0;
        for (AppointmentContact contact : agenda.startingBetween(now, now.plus(LOOKAHEAD))) {
            try {
                switch (remind(contact, now)) {
                    case SENT -> sent++;
                    case FAILED -> failed++;
                    case SKIPPED -> { }
                }
            } catch (RuntimeException e) {
                log.warn("Recordatorio sin procesar, se reintenta en el siguiente tick si no estaba marcado: {}",
                        SafeErrors.describe(e));
                failed++;
            }
        }
        return new Result(sent, failed);
    }

    private enum Outcome { SKIPPED, SENT, FAILED }

    private Outcome remind(AppointmentContact contact, Instant now) {
        Appointment a = contact.appointment();
        Optional<Business> business = businesses.findById(a.business());
        Optional<AgendaSettings> settings = business.flatMap(Business::agendaSettings);
        if (settings.isEmpty() || settings.get().reminders() == null || !due(a, contact.createdAt(), now)) {
            return Outcome.SKIPPED;
        }
        if (!consents.consent(a.business(), a.owner()).map(ReminderConsent::reminders).orElse(false)) {
            return Outcome.SKIPPED;
        }
        LocalDateTime start = LocalDateTime.ofInstant(a.interval().start(), zone);
        if (!usage.markOnce("recordatorio:" + a.id() + ":" + start.toLocalDate())) {
            return Outcome.SKIPPED;
        }
        // Desde aquí la marca está puesta: nada puede lanzar sin que el recordatorio se pierda.
        boolean open = windowOpen(a, now);
        ReminderVia via = open ? ReminderVia.LIBRE : ReminderVia.PLANTILLA;
        int lead = (int) Math.min(MAX_LEAD_MINUTES, Math.max(0, Duration.between(now, a.interval().start()).toMinutes()));
        try {
            if (open) {
                sender.sendInteractive(business.get(), contact.phone(), free(business.get(), settings.get(), a, start));
            } else {
                sender.sendTemplate(business.get(), contact.phone(), template(settings.get(), a, start));
            }
            telemetry.record(new Reminder(a.business(), a.owner(), via, ReminderResult.ENVIADO, null, lead));
            return Outcome.SENT;
        } catch (WhatsAppSendException e) {
            log.warn("Recordatorio no enviado ({}): {}", via.wire(), SafeErrors.describe(e));
            telemetry.record(new Reminder(a.business(), a.owner(), via, ReminderResult.ERROR, e.metaErrorCode(), lead));
            return Outcome.FAILED;
        } catch (RuntimeException e) {
            log.warn("Recordatorio no enviado ({}): {}", via.wire(), SafeErrors.describe(e));
            telemetry.record(new Reminder(a.business(), a.owner(), via, ReminderResult.ERROR, null, lead));
            return Outcome.FAILED;
        }
    }

    /**
     * Si el cliente escribió en las últimas 24 h (con margen). Si no se puede leer, la plantilla: vale con la ventana
     * abierta o cerrada, y el recordatorio ya está marcado, así que no se puede dejar sin salir.
     */
    private boolean windowOpen(Appointment a, Instant now) {
        try {
            return activity.lastInboundAt(a.business(), a.owner())
                    .map(last -> Duration.between(last, now).compareTo(window) <= 0)
                    .orElse(false);
        } catch (RuntimeException e) {
            log.warn("No se pudo leer la última actividad de un contacto, el recordatorio va con la plantilla: {}",
                    SafeErrors.describe(e));
            return false;
        }
    }

    /**
     * Toca ahora: el día antes de la cita, desde las 18:00 y hasta tres horas después (si a las 18:00 el servicio no
     * estaba, sale hasta las 21:00; de noche, nunca). No, si la cita se pidió con menos de 12 h de antelación o
     * menos de 3 h antes de la hora del recordatorio.
     */
    static boolean due(Appointment a, Instant createdAt, Instant now, ZoneId zone) {
        Instant dueAt = LocalDateTime.ofInstant(a.interval().start(), zone).toLocalDate().minusDays(1)
                .atTime(ReminderSettings.HOUR).atZone(zone).toInstant();
        return !now.isBefore(dueAt) && now.isBefore(dueAt.plus(ReminderSettings.WINDOW))
                && Duration.between(createdAt, a.interval().start()).compareTo(ReminderSettings.MIN_NOTICE) >= 0
                && !createdAt.isAfter(dueAt.minus(ReminderSettings.MIN_AFTER_BOOKING));
    }

    private boolean due(Appointment a, Instant createdAt, Instant now) {
        return due(a, createdAt, now, zone);
    }

    /** El recordatorio como mensaje de servicio, con los mismos botones que la plantilla. */
    private static Buttons free(Business business, AgendaSettings settings, Appointment a, LocalDateTime start) {
        return new Buttons("Hola. Te recordamos tu cita de mañana en " + business.name() + ": " + serviceName(settings, a)
                + " el " + CalendarText.dayMonth(start.toLocalDate()) + " a las " + CalendarText.time(start.toLocalTime())
                + ".\n\nSi no puedes venir, avísanos con los botones de abajo. Responde BAJA para no recibir más recordatorios.",
                List.of(new Button(new Attend(a.id()).id(), "Allí estaré"),
                        new Button(new StartChange(a.id()).id(), "Cambiar la cita"),
                        new Button(new StartCancel(a.id()).id(), "Cancelar la cita")));
    }

    /** La plantilla del negocio: servicio, día y hora en el cuerpo, y los tres botones con sus ids. */
    private static TemplateMessage template(AgendaSettings settings, Appointment a, LocalDateTime start) {
        ReminderSettings reminders = settings.reminders();
        return new TemplateMessage(reminders.template(), reminders.language(),
                List.of(serviceName(settings, a), CalendarText.dayMonth(start.toLocalDate()),
                        CalendarText.time(start.toLocalTime())),
                List.of(new Attend(a.id()).id(), new StartChange(a.id()).id(), new StartCancel(a.id()).id()));
    }

    private static String serviceName(AgendaSettings settings, Appointment a) {
        return settings.service(a.service()).map(s -> s.name()).orElse(a.service());
    }
}
