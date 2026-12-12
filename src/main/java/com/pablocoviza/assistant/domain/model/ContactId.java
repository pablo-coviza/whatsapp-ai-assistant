package com.pablocoviza.assistant.domain.model;

import java.util.Objects;

/** Número de WhatsApp del cliente final, en el formato que manda Meta (sin +). */
public record ContactId(String phoneNumber) {

    public ContactId {
        Objects.requireNonNull(phoneNumber, "phoneNumber");
        if (!phoneNumber.matches("\\d{6,15}")) {
            throw new IllegalArgumentException("Número de contacto no válido");
        }
    }
}
