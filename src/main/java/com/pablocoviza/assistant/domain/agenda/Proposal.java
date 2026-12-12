package com.pablocoviza.assistant.domain.agenda;

import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.time.Instant;
import java.util.Objects;

/**
 * Lo que el código propone al cliente y solo se ejecuta si pulsa el botón de confirmar (invariante I5).
 * id: aleatorio de 128 bits; es la clave de idempotencia de la acción en la agenda y, al reservar, el id
 * de la cita. appointment: la cita que se cambia o se cancela (null al reservar). interval: el hueco
 * nuevo (al cancelar, el de la cita). leaseUntil: plazo de la reclamación en curso, o null. professional: el
 * que pidió el cliente al reservar, o null si le vale cualquiera (se apunta al primero libre).
 */
public record Proposal(
        String id,
        BusinessId business,
        ContactPseudonym contact,
        Kind kind,
        String service,
        Interval interval,
        String appointment,
        Instant createdAt,
        Instant expiresAt,
        State state,
        Instant leaseUntil,
        String professional) {

    public enum Kind { BOOK, RESCHEDULE, CANCEL }

    /**
     * PROPOSED: esperando la pulsación. IN_PROGRESS: reclamada por una pulsación. El resto son finales:
     * DONE, TAKEN (el hueco se ocupó), UNVERIFIED (la relectura no cuadró), REJECTED (caducada, no válida o
     * por encima de un tope) y DISCARDED (el cliente dijo que no).
     */
    public enum State { PROPOSED, IN_PROGRESS, DONE, TAKEN, UNVERIFIED, REJECTED, DISCARDED }

    public Proposal {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(business, "business");
        Objects.requireNonNull(contact, "contact");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(service, "service");
        Objects.requireNonNull(interval, "interval");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
        Objects.requireNonNull(state, "state");
        if (!id.matches("[A-Za-z0-9_-]{22}")) {
            throw new IllegalArgumentException("Id de propuesta no válido");
        }
        if (kind == Kind.BOOK ? appointment != null : appointment == null) {
            throw new IllegalArgumentException("Solo cambiar y cancelar llevan la cita");
        }
        if (professional != null && !professional.matches("[a-z][a-z0-9]{1,7}")) {
            throw new IllegalArgumentException("Id de profesional no válido");
        }
    }

    /** Sin profesional pedido. */
    public Proposal(String id, BusinessId business, ContactPseudonym contact, Kind kind, String service,
            Interval interval, String appointment, Instant createdAt, Instant expiresAt, State state, Instant leaseUntil) {
        this(id, business, contact, kind, service, interval, appointment, createdAt, expiresAt, state, leaseUntil, null);
    }

    public boolean expiredAt(Instant now) {
        return !now.isBefore(expiresAt);
    }

    public Proposal withState(State newState, Instant newLeaseUntil) {
        return new Proposal(id, business, contact, kind, service, interval, appointment, createdAt, expiresAt,
                newState, newLeaseUntil, professional);
    }
}
