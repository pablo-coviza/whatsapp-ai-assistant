package com.pablocoviza.assistant.domain.agenda;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Huecos libres de un servicio, calculados por código y nunca por el modelo (invariante I3). Un hueco:
 * <ul>
 *   <li>empieza en la rejilla de su tramo (inicio del tramo más un múltiplo del paso) y acaba, con el
 *       margen, dentro del mismo tramo: no cruza la pausa de mediodía;</li>
 *   <li>no cae en un día cerrado ni fuera del horizonte (de hoy a hoy más horizonte menos uno);</li>
 *   <li>empieza después de ahora más la antelación mínima;</li>
 *   <li>no se solapa con nada ocupado, salvo con la cita que se está cambiando;</li>
 *   <li>no tiene el inicio ni el fin en una hora repetida u omitida por el cambio de hora, ni el cambio
 *       dentro: no hay forma de desambiguarlo en un botón.</li>
 * </ul>
 */
public final class SlotCalculator {

    private final AgendaSettings settings;
    private final ZoneId zone;

    public SlotCalculator(AgendaSettings settings, ZoneId zone) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.zone = Objects.requireNonNull(zone, "zone");
    }

    public LocalDate today(Instant now) {
        return LocalDate.ofInstant(now, zone);
    }

    public LocalDate lastDay(Instant now) {
        return today(now).plusDays(settings.horizonDays() - 1L);
    }

    public boolean withinHorizon(LocalDate date, Instant now) {
        return !date.isBefore(today(now)) && !date.isAfter(lastDay(now));
    }

    /** Desde el comienzo de from hasta el de to más un día, en la zona: para pedir lo ocupado de esos días. */
    public Interval span(LocalDate from, LocalDate to) {
        return new Interval(from.atStartOfDay(zone).toInstant(), to.plusDays(1).atStartOfDay(zone).toInstant());
    }

    /** Huecos libres de ese día, en orden. excludeAppointment: la cita que se cambia, o null. */
    public List<Interval> freeSlots(LocalDate date, BookableService service, List<BusyInterval> busy,
            String excludeAppointment, Instant now) {
        List<Interval> free = new ArrayList<>();
        if (!withinHorizon(date, now) || settings.closedDates().contains(date)) {
            return free;
        }
        Duration length = settings.occupies(service);
        Instant earliest = now.plus(settings.minNotice());
        for (TimeRange range : settings.hoursOn(date.getDayOfWeek())) {
            LocalDateTime rangeEnd = date.atTime(range.end());
            for (LocalDateTime start = date.atTime(range.start());
                    !start.plus(length).isAfter(rangeEnd) && start.toLocalDate().equals(date);
                    start = start.plus(settings.step())) {
                Interval slot = interval(start, length);
                if (slot != null && !slot.start().isBefore(earliest) && free(slot, busy, excludeAppointment)) {
                    free.add(slot);
                }
            }
        }
        return free;
    }

    /** El hueco que empieza a esa hora local, si está libre ahora mismo. */
    public Optional<Interval> freeSlotAt(LocalDateTime start, BookableService service, List<BusyInterval> busy,
            String excludeAppointment, Instant now) {
        return freeSlots(start.toLocalDate(), service, busy, excludeAppointment, now).stream()
                .filter(slot -> LocalDateTime.ofInstant(slot.start(), zone).equals(start))
                .findFirst();
    }

    /** Null si el inicio o el fin no existen o se repiten por el cambio de hora, o si el cambio cae dentro. */
    private Interval interval(LocalDateTime localStart, Duration length) {
        LocalDateTime localEnd = localStart.plus(length);
        if (zone.getRules().getValidOffsets(localStart).size() != 1
                || zone.getRules().getValidOffsets(localEnd).size() != 1) {
            return null;
        }
        Instant start = ZonedDateTime.of(localStart, zone).toInstant();
        Instant end = ZonedDateTime.of(localEnd, zone).toInstant();
        return Duration.between(start, end).equals(length) ? new Interval(start, end) : null;
    }

    private static boolean free(Interval slot, List<BusyInterval> busy, String excludeAppointment) {
        for (BusyInterval taken : busy) {
            if (excludeAppointment != null && excludeAppointment.equals(taken.appointmentId())) {
                continue;
            }
            if (slot.overlaps(taken.interval())) {
                return false;
            }
        }
        return true;
    }

    public LocalTime localTime(Instant instant) {
        return LocalTime.ofInstant(instant, zone);
    }

    public LocalDate localDate(Instant instant) {
        return LocalDate.ofInstant(instant, zone);
    }

    public ZoneId zone() {
        return zone;
    }
}
