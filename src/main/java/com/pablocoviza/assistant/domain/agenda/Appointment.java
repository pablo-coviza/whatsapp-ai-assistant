package com.pablocoviza.assistant.domain.agenda;

import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.util.Objects;

/**
 * Una cita de la agenda. owner: el seudónimo del cliente que la reservó. byAssistant: la creó el
 * asistente; solo esas se pueden cambiar o cancelar por WhatsApp.
 */
public record Appointment(
        String id,
        BusinessId business,
        String professional,
        String service,
        Interval interval,
        ContactPseudonym owner,
        Status status,
        boolean byAssistant) {

    public enum Status { CONFIRMED, CANCELLED }

    public Appointment {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(business, "business");
        Objects.requireNonNull(professional, "professional");
        Objects.requireNonNull(service, "service");
        Objects.requireNonNull(interval, "interval");
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(status, "status");
    }

    public boolean active() {
        return status == Status.CONFIRMED;
    }
}
