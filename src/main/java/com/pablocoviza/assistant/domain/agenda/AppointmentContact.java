package com.pablocoviza.assistant.domain.agenda;

import com.pablocoviza.assistant.domain.model.ContactId;
import java.time.Instant;
import java.util.Objects;

/**
 * Una cita con lo que hace falta para escribir al cliente sin que él escriba antes (el recordatorio): su teléfono,
 * que la agenda guarda cifrado, y cuándo se pidió. Solo sale de la agenda por startingBetween y no se registra.
 */
public record AppointmentContact(Appointment appointment, ContactId phone, Instant createdAt) {

    public AppointmentContact {
        Objects.requireNonNull(appointment, "appointment");
        Objects.requireNonNull(phone, "phone");
        Objects.requireNonNull(createdAt, "createdAt");
    }

    @Override
    public String toString() {
        return "AppointmentContact[" + appointment + "]";
    }
}
