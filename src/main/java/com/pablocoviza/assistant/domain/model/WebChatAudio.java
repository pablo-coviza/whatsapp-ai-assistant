package com.pablocoviza.assistant.domain.model;

import java.time.Duration;
import java.util.Objects;

/**
 * Un audio grabado con el micrófono de un chat de la web (docs/chat-web-api.md, «Audio»). chat: a qué chat va.
 * conversationId: el identificador aleatorio de la pestaña, como en un mensaje escrito. bytes y mimeType: el audio tal
 * como lo grabó el navegador. declaredDuration: lo que el navegador dice que dura; no se puede comprobar y puede
 * mentir a la baja, así que lo que se cobra y se cuenta sale de lo que factura quien transcribe. clientIp: la IP del
 * visitante, solo para su tope del día. Nada de esto se guarda ni se registra: ni el audio, ni la IP, ni el id.
 */
public record WebChatAudio(BusinessId chat, String conversationId, byte[] bytes, String mimeType,
        Duration declaredDuration, String clientIp) {

    public WebChatAudio {
        Objects.requireNonNull(chat, "chat");
        Objects.requireNonNull(conversationId, "conversationId");
        Objects.requireNonNull(bytes, "bytes");
        Objects.requireNonNull(mimeType, "mimeType");
        Objects.requireNonNull(declaredDuration, "declaredDuration");
        Objects.requireNonNull(clientIp, "clientIp");
    }

    /** Ni los bytes, ni la IP, ni el id de la conversación se imprimen. */
    @Override
    public String toString() {
        return "WebChatAudio[" + chat.value() + ", " + bytes.length + " bytes, " + declaredDuration.toMillis() + " ms]";
    }
}
