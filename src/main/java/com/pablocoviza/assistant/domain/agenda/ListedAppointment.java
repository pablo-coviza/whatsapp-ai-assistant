package com.pablocoviza.assistant.domain.agenda;

import java.util.Objects;

/**
 * Una cita tal como la ve el negocio en su panel: la cita y, del cliente, solo las tres últimas cifras de su
 * WhatsApp (vacías en una cita de antes de guardarse el teléfono).
 */
public record ListedAppointment(Appointment appointment, String hint) {

    public ListedAppointment {
        Objects.requireNonNull(appointment, "appointment");
        hint = hint == null ? "" : hint;
    }
}
