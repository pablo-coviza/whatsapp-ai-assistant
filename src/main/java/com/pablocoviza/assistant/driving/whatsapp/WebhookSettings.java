package com.pablocoviza.assistant.driving.whatsapp;

import java.util.Objects;

/** verifyToken: el texto que se pone en Meta al dar de alta el webhook. */
public record WebhookSettings(String verifyToken) {

    public WebhookSettings {
        Objects.requireNonNull(verifyToken, "verifyToken");
        if (verifyToken.length() < 16) {
            throw new IllegalArgumentException("El verify token debe tener al menos 16 caracteres");
        }
    }
}
