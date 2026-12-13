package com.pablocoviza.assistant.domain.model;

import java.util.Objects;

/**
 * Lo que vuelve al navegador de un audio del chat de la web: el texto que se entendió, para que el visitante lo vea
 * en la caja y lo envíe él, o por qué no hay texto. El chat no contesta al audio: contesta al texto cuando llega
 * como un mensaje escrito más.
 */
public record WebChatTranscript(Kind kind, String text) {

    public WebChatTranscript {
        Objects.requireNonNull(kind, "kind");
        text = text == null ? "" : text;
    }

    public static WebChatTranscript of(Kind kind) {
        return new WebChatTranscript(kind, "");
    }

    /**
     * HEARD: transcrito. UNCLEAR: transcrito, pero no se entendió nada. LIMIT: un tope lo paró (el de la IP, el de la
     * conversación, el del chat en el día o el de voz del mes). TOO_LONG: dura o pesa más de lo que admite el chat.
     * UNSUPPORTED: un tipo de audio que no se admite. FAILED: no se pudo transcribir.
     */
    public enum Kind { HEARD, UNCLEAR, LIMIT, TOO_LONG, UNSUPPORTED, FAILED }

    /** El texto no se imprime: solo cuánto mide. */
    @Override
    public String toString() {
        return "WebChatTranscript[" + kind + ", " + text.length() + " caracteres]";
    }
}
