package com.pablocoviza.assistant.domain.model;

import java.time.Instant;
import java.util.Objects;

/**
 * Lo que se sabe de la desconexión del número de un negocio mientras dure: qué avisó Meta (PARTNER_REMOVED o
 * ACCOUNT_OFFBOARDED), el motivo y quién la inició (null si Meta no los dijo) y cuándo se anotó. Mientras exista, el
 * asistente no contesta en ese número. Sin ids de Meta ni teléfonos.
 */
public record AccountDisconnection(AccountKind kind, DisconnectReason reason, Initiator initiatedBy, Instant at) {

    public AccountDisconnection {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(at, "at");
        if (!kind.disconnects()) {
            throw new IllegalArgumentException("Solo PARTNER_REMOVED y ACCOUNT_OFFBOARDED son una desconexión");
        }
    }
}
