package com.pablocoviza.assistant.domain.agenda;

import com.pablocoviza.assistant.domain.model.BusinessId;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Un tramo que el negocio ha cerrado desde su panel (docs/panel-negocio.md): un hueco, un día o unas vacaciones de
 * un profesional. Ocupa la agenda como una cita (el asistente no ofrece ni reserva ahí) pero no es de nadie.
 */
public record AgendaBlock(String id, BusinessId business, String professional, Interval interval, Reason reason,
        Instant createdAt) {

    public enum Reason { HUECO, CIERRE, VACACIONES }

    public static final Duration MIN_LENGTH = Duration.ofMinutes(5);
    public static final Duration MAX_LENGTH = Duration.ofDays(31);

    public AgendaBlock {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(business, "business");
        Objects.requireNonNull(professional, "professional");
        Objects.requireNonNull(interval, "interval");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(createdAt, "createdAt");
        Duration length = Duration.between(interval.start(), interval.end());
        if (length.compareTo(MIN_LENGTH) < 0 || length.compareTo(MAX_LENGTH) > 0) {
            throw new IllegalArgumentException("Un bloqueo dura de 5 minutos a 31 días");
        }
    }
}
