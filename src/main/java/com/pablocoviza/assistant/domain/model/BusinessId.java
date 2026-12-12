package com.pablocoviza.assistant.domain.model;

import java.util.Objects;

/** Identificador corto del negocio: minúsculas, números y guiones (estudio-nora). */
public record BusinessId(String value) {

    public BusinessId {
        Objects.requireNonNull(value, "value");
        if (!value.matches("[a-z0-9]+(-[a-z0-9]+)*")) {
            throw new IllegalArgumentException("BusinessId no válido: solo minúsculas, números y guiones");
        }
    }
}
