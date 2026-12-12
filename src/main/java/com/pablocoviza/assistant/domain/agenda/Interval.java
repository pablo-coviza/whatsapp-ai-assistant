package com.pablocoviza.assistant.domain.agenda;

import java.time.Instant;
import java.util.Objects;

/** Intervalo de tiempo [start, end). Dos citas seguidas (una acaba cuando empieza la otra) no se solapan. */
public record Interval(Instant start, Instant end) {

    public Interval {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        if (!start.isBefore(end)) {
            throw new IllegalArgumentException("Intervalo vacío o al revés");
        }
    }

    public boolean overlaps(Interval other) {
        return start.isBefore(other.end) && other.start.isBefore(end);
    }
}
