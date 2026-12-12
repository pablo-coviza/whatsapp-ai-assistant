package com.pablocoviza.assistant.domain.agenda;

import java.time.LocalTime;
import java.util.Objects;

/** Tramo de apertura de un día, en hora local: [start, end). */
public record TimeRange(LocalTime start, LocalTime end) {

    public TimeRange {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        if (!start.isBefore(end)) {
            throw new IllegalArgumentException("Tramo de horario vacío o al revés: " + start + "-" + end);
        }
    }

    /** "10:00-14:00". */
    public static TimeRange parse(String text) {
        String[] parts = text.strip().split("-");
        if (parts.length != 2) {
            throw new IllegalArgumentException("Tramo de horario no válido: " + text);
        }
        return new TimeRange(LocalTime.parse(parts[0].strip()), LocalTime.parse(parts[1].strip()));
    }
}
