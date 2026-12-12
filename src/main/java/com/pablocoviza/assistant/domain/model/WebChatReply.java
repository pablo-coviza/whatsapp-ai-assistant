package com.pablocoviza.assistant.domain.model;

import java.util.Objects;

/** Lo que contesta el chat de la web: de la IA, la respuesta fija si no hay IA, o la de una cuota pasada. */
public record WebChatReply(String text, Kind kind) {

    public WebChatReply {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(kind, "kind");
    }

    public enum Kind { AI, FALLBACK, LIMIT }
}
