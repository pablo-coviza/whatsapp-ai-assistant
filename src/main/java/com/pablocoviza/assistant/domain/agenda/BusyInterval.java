package com.pablocoviza.assistant.domain.agenda;

import java.util.Objects;

/**
 * Tiempo ocupado en la agenda de un profesional. appointmentId sirve para no contar la propia cita al
 * cambiarla; es null si el hueco lo ocupa otra cosa (un descanso apuntado en la agenda del negocio).
 * Sin dueño ni servicio: para calcular huecos no hacen falta.
 */
public record BusyInterval(String appointmentId, Interval interval) {

    public BusyInterval {
        Objects.requireNonNull(interval, "interval");
    }
}
