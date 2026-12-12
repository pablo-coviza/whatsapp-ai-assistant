package com.pablocoviza.assistant.domain.model;

import java.time.Instant;
import java.util.Objects;

/**
 * Un contacto al que el asistente no contesta nunca, excluido por el negocio desde su panel: su seudónimo, las tres
 * últimas cifras de su número (para que el negocio lo reconozca; no es el número) y desde cuándo.
 */
public record ExcludedContact(ContactPseudonym contact, String hint, Instant since) {

    public ExcludedContact {
        Objects.requireNonNull(contact, "contact");
        Objects.requireNonNull(since, "since");
        hint = hint == null ? "" : hint;
        if (!hint.matches("\\d{0,3}")) {
            throw new IllegalArgumentException("La pista son las tres últimas cifras, como mucho");
        }
    }

    /** Las tres últimas cifras de un número: lo único que el panel enseña de él. */
    public static String hintOf(ContactId phone) {
        String digits = phone.phoneNumber();
        return digits.substring(Math.max(0, digits.length() - 3));
    }
}
