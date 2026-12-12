package com.pablocoviza.assistant.driving.whatsapp;

import com.pablocoviza.assistant.application.service.SafeErrors;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.IncomingMessage;
import com.pablocoviza.assistant.domain.model.MediaRef;
import com.pablocoviza.assistant.domain.model.MessageType;
import com.pablocoviza.assistant.domain.model.OrphanMediaFailure;
import com.pablocoviza.assistant.driving.whatsapp.dto.WebhookPayload;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Saca los mensajes de un webhook. Los avisos de estado (entregado, leído)
 * llegan sin "messages" y se ignoran. Un mensaje con datos raros se descarta
 * sin tumbar el resto del lote. Las pulsaciones de botones, listas y botones de plantilla llevan su id, y los
 * audios, la referencia de su medio.
 */
public class IncomingMessageFromWebhookMapper {

    private static final Logger log = LoggerFactory.getLogger(IncomingMessageFromWebhookMapper.class);
    /** El de un botón (256); el de una fila es menor (200). */
    private static final int MAX_CHOICE_ID = 256;

    public List<IncomingMessage> incomingMessagesFrom(WebhookPayload payload) {
        List<IncomingMessage> result = new ArrayList<>();
        for (WebhookPayload.Value value : messageValues(payload)) {
            if (value.messages() == null) {
                continue;
            }
            for (WebhookPayload.Message message : value.messages()) {
                incomingMessageFrom(value.metadata().phoneNumberId(), message).ifPresent(result::add);
            }
        }
        return result;
    }

    /**
     * Los 131052 que no se pueden contestar: los de un mensaje sin id o sin un remitente que valga, y los que
     * llegan en los errores del aviso, sin mensaje. Uno por cada vez, con el número del negocio y nada más.
     */
    public List<OrphanMediaFailure> orphanMediaFailuresFrom(WebhookPayload payload) {
        List<OrphanMediaFailure> result = new ArrayList<>();
        for (WebhookPayload.Value value : messageValues(payload)) {
            String phoneNumberId = value.metadata().phoneNumberId();
            if (value.messages() != null) {
                for (WebhookPayload.Message message : value.messages()) {
                    if (message != null && mediaFailed(message.errors()) && !attributable(message)) {
                        result.add(new OrphanMediaFailure(phoneNumberId));
                    }
                }
            }
            if (mediaFailed(value.errors())) {
                result.add(new OrphanMediaFailure(phoneNumberId));
            }
        }
        return result;
    }

    /** Los avisos del campo messages que dicen de qué número son. */
    private static List<WebhookPayload.Value> messageValues(WebhookPayload payload) {
        List<WebhookPayload.Value> result = new ArrayList<>();
        if (payload == null || payload.entry() == null) {
            return result;
        }
        for (WebhookPayload.Entry entry : payload.entry()) {
            if (entry == null || entry.changes() == null) {
                continue;
            }
            for (WebhookPayload.Change change : entry.changes()) {
                if (change == null) {
                    continue;
                }
                WebhookPayload.Value value = change.value();
                if ("messages".equals(change.field()) && value != null && value.metadata() != null
                        && value.metadata().phoneNumberId() != null) {
                    result.add(value);
                }
            }
        }
        return result;
    }

    private Optional<IncomingMessage> incomingMessageFrom(String phoneNumberId, WebhookPayload.Message message) {
        try {
            IncomingMessage.Choice choice = choice(message);
            MessageType type = switch (message.type() == null ? "" : message.type()) {
                case "text" -> MessageType.TEXT;
                case "audio" -> MessageType.AUDIO;
                case "interactive", "button" -> choice != null ? MessageType.INTERACTIVE : MessageType.UNSUPPORTED;
                default -> MessageType.UNSUPPORTED;
            };
            String text = type == MessageType.TEXT && message.text() != null ? message.text().body() : "";
            return Optional.of(new IncomingMessage(message.id(), phoneNumberId, new ContactId(message.from()), type,
                    text, sentAt(message), type == MessageType.INTERACTIVE ? choice : null,
                    type == MessageType.AUDIO ? media(message.audio()) : null, mediaFailed(message.errors())));
        } catch (RuntimeException e) {
            log.warn("Mensaje del webhook descartado por datos no válidos: {}", SafeErrors.describe(e));
            return Optional.empty();
        }
    }

    /** Si el mensaje tiene id y un remitente que valga: lo mismo que pide un mensaje para atenderse. */
    private static boolean attributable(WebhookPayload.Message message) {
        try {
            new ContactId(message.from());
            return message.id() != null;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** La referencia del medio, o null si no viene o su id no son cifras: ese audio no se podrá descargar. */
    private static MediaRef media(WebhookPayload.Audio audio) {
        return audio != null && MediaRef.validId(audio.id())
                ? new MediaRef(audio.id(), audio.mimeType(), Boolean.TRUE.equals(audio.voice()))
                : null;
    }

    private static boolean mediaFailed(List<WebhookPayload.MessageError> errors) {
        return errors != null && errors.stream()
                .anyMatch(error -> error != null && error.code() != null && error.code() == OrphanMediaFailure.META_ERROR_CODE);
    }

    /**
     * El id de un button_reply o de un list_reply, si lo trae y tiene una forma razonable (lo validará el caso
     * de uso). Otros interactivos (respuestas de Flows, por ejemplo) no se entienden: null.
     */
    private static IncomingMessage.Choice choice(WebhookPayload.Message message) {
        if ("button".equals(message.type())) {
            // El botón de respuesta rápida de una plantilla: su payload es el id que puso el asistente.
            String payload = message.button() == null ? null : message.button().payload();
            return payload != null && !payload.isEmpty() && payload.length() <= MAX_CHOICE_ID
                    ? new IncomingMessage.Choice(payload, IncomingMessage.Choice.Source.TEMPLATE) : null;
        }
        WebhookPayload.Interactive interactive = message.interactive();
        if (!"interactive".equals(message.type()) || interactive == null) {
            return null;
        }
        WebhookPayload.Reply reply;
        IncomingMessage.Choice.Source source;
        if ("button_reply".equals(interactive.type()) && interactive.buttonReply() != null) {
            reply = interactive.buttonReply();
            source = IncomingMessage.Choice.Source.BUTTON;
        } else if ("list_reply".equals(interactive.type()) && interactive.listReply() != null) {
            reply = interactive.listReply();
            source = IncomingMessage.Choice.Source.LIST;
        } else {
            return null;
        }
        String id = reply.id();
        return id != null && !id.isEmpty() && id.length() <= MAX_CHOICE_ID ? new IncomingMessage.Choice(id, source) : null;
    }

    /** null si Meta no manda un timestamp legible: la aplicación decide qué hacer. */
    private Instant sentAt(WebhookPayload.Message message) {
        try {
            return Instant.ofEpochSecond(Long.parseLong(message.timestamp()));
        } catch (RuntimeException e) {
            return null;
        }
    }
}
