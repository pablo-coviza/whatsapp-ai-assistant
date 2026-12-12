package com.pablocoviza.assistant.domain.model;

import com.pablocoviza.assistant.domain.agenda.TimeRange;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.time.format.TextStyle;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * El horario de un negocio en su ficha: tramos por día de la semana y días cerrados. Sirve para decirle al cliente
 * cuándo le contesta una persona cuando el asistente le pasa al negocio (plan C4: «nunca promete “ahora” fuera del
 * horario de la ficha»). Con agenda, es el de la agenda; sin ella, el de la ficha (hours); sin ninguno, no se
 * promete hora.
 */
public record OpeningHours(Map<DayOfWeek, List<TimeRange>> hours, Set<LocalDate> closedDates) {

    /** Hasta dónde se busca el siguiente día abierto: unas vacaciones de dos semanas se contestan igual. */
    private static final int MAX_DAYS_AHEAD = 21;

    public OpeningHours {
        Objects.requireNonNull(hours, "hours");
        Objects.requireNonNull(closedDates, "closedDates");
        Map<DayOfWeek, List<TimeRange>> sorted = new EnumMap<>(DayOfWeek.class);
        hours.forEach((day, ranges) -> {
            List<TimeRange> copy = new ArrayList<>(ranges);
            copy.sort(Comparator.comparing(TimeRange::start));
            for (int i = 1; i < copy.size(); i++) {
                if (copy.get(i).start().isBefore(copy.get(i - 1).end())) {
                    throw new IllegalArgumentException("Tramos de horario solapados el "
                            + day.getDisplayName(TextStyle.FULL, Locale.ROOT));
                }
            }
            if (!copy.isEmpty()) {
                sorted.put(day, List.copyOf(copy));
            }
        });
        if (sorted.isEmpty()) {
            throw new IllegalArgumentException("El horario no abre ningún día");
        }
        hours = Map.copyOf(sorted);
        closedDates = Set.copyOf(closedDates);
    }

    /**
     * El siguiente tramo en el que alguien del negocio puede contestar, desde now. Si ahora mismo está abierto y
     * queda al menos margin hasta el cierre, ese tramo (open = true: «hoy antes de las 14:00»); si no, el siguiente
     * tramo de hoy o del primer día abierto (open = false: «hoy entre las 16:00 y las 20:00», «el lunes 27 de
     * octubre entre las 10:00 y las 14:00»). Vacío si no abre en tres semanas.
     */
    public Optional<Opening> next(ZonedDateTime now, Duration margin) {
        LocalDate today = now.toLocalDate();
        LocalTime time = now.toLocalTime();
        for (int ahead = 0; ahead <= MAX_DAYS_AHEAD; ahead++) {
            LocalDate date = today.plusDays(ahead);
            if (closedDates.contains(date)) {
                continue;
            }
            for (TimeRange range : hours.getOrDefault(date.getDayOfWeek(), List.of())) {
                if (ahead > 0 || !time.isAfter(range.start())) {
                    return Optional.of(new Opening(date, range.start(), range.end(), false));
                }
                if (time.isBefore(range.end().minus(margin))) {
                    return Optional.of(new Opening(date, range.start(), range.end(), true));
                }
            }
        }
        return Optional.empty();
    }

    /** Un tramo en el que el negocio puede contestar. open: ahora mismo está dentro de él. */
    public record Opening(LocalDate date, LocalTime start, LocalTime end, boolean open) {
    }
}
