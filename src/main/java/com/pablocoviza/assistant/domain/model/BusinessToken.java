package com.pablocoviza.assistant.domain.model;

import java.util.Objects;

/**
 * El token de acceso de un negocio en la Cloud API de WhatsApp (el business token que devuelve Embedded Signup, o
 * el de un usuario del sistema). Es un secreto: nunca se imprime ni se registra; toString lo tapa.
 */
public record BusinessToken(String value) {

    public BusinessToken {
        Objects.requireNonNull(value, "value");
        if (value.isBlank()) {
            throw new IllegalArgumentException("El token no puede estar vacío");
        }
    }

    @Override
    public String toString() {
        return "BusinessToken[oculto]";
    }
}
