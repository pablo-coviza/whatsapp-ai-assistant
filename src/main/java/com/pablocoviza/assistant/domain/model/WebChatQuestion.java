package com.pablocoviza.assistant.domain.model;

import java.util.List;
import java.util.Objects;

/**
 * Un mensaje del chat de la web. chat: a qué chat va (el de Pablo o el de un cliente). conversationId: el
 * identificador aleatorio de la pestaña (un UUID que crea el navegador; no es un dato de la persona). history: lo
 * que el navegador dice que se habló antes, del más antiguo al más nuevo; no se puede comprobar, así que solo
 * sirve de contexto. clientIp: la IP del visitante, solo para su cuota diaria; nunca se guarda ni se registra tal
 * cual.
 */
public record WebChatQuestion(BusinessId chat, String conversationId, String text, List<Turn> history,
        String clientIp) {

    public WebChatQuestion {
        Objects.requireNonNull(chat, "chat");
        Objects.requireNonNull(conversationId, "conversationId");
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(clientIp, "clientIp");
        history = history == null ? List.of() : List.copyOf(history);
    }

    public record Turn(Speaker speaker, String text) {

        public Turn {
            Objects.requireNonNull(speaker, "speaker");
            Objects.requireNonNull(text, "text");
        }
    }

    public enum Speaker { VISITOR, ASSISTANT }
}
