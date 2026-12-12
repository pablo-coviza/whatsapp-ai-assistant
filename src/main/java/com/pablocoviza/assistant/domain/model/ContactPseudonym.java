package com.pablocoviza.assistant.domain.model;

import java.util.Objects;

/**
 * Seudónimo de un contacto dentro de un negocio: HMAC(clave del negocio,
 * teléfono + sal del contacto). Es lo único del contacto que va a logs,
 * métricas y claves de Firestore. Sin la sal, no se enlaza con la persona.
 */
public record ContactPseudonym(String value) {

    public ContactPseudonym {
        Objects.requireNonNull(value, "value");
        if (!value.matches("[A-Za-z0-9_-]{16,64}")) {
            throw new IllegalArgumentException("Seudónimo no válido");
        }
    }

    @Override
    public String toString() {
        return value;
    }
}
