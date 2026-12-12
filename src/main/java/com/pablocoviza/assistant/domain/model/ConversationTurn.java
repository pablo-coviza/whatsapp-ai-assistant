package com.pablocoviza.assistant.domain.model;

import java.time.Instant;
import java.util.Objects;

/**
 * Un turno de la conversación de un contacto con el asistente por WhatsApp: quién habló, qué dijo y cuándo. Es lo
 * único que se recuerda de un cliente, y solo durante la retención (24 h): cifrado en reposo y nunca en logs.
 * voice: lo que dijo el cliente es la transcripción de una nota de voz, que puede tener errores.
 */
public record ConversationTurn(Speaker speaker, String text, Instant at, boolean voice) {

    public ConversationTurn {
        Objects.requireNonNull(speaker, "speaker");
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(at, "at");
    }

    public ConversationTurn(Speaker speaker, String text, Instant at) {
        this(speaker, text, at, false);
    }

    public enum Speaker { CLIENTE, ASISTENTE }
}
