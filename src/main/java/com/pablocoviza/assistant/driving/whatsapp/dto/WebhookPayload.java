package com.pablocoviza.assistant.driving.whatsapp.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Solo los campos que usa el asistente del webhook de la Cloud API de WhatsApp. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record WebhookPayload(String object, List<Entry> entry) {

    /** time: la hora del aviso según Meta, en segundos Unix; solo se usa para ordenar los account_update. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Entry(String id, Long time, List<Change> changes) {

        public Entry(String id, List<Change> changes) {
            this(id, null, changes);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Change(String field, Value value) {
    }

    /**
     * event, waba_info y disconnection_info son de account_update (coexistencia). De ese campo no se lee phone_number:
     * es un teléfono. history y state_sync (history, smb_app_state_sync) tampoco se leen: traen mensajes y contactos.
     * errors: los errores del aviso, que llegan sin mensaje (solo con metadata); de cada uno, solo el código.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Value(
            Metadata metadata,
            List<Message> messages,
            List<Status> statuses,
            @JsonProperty("message_echoes") List<Echo> messageEchoes,
            String event,
            @JsonProperty("waba_info") WabaInfo wabaInfo,
            @JsonProperty("disconnection_info") DisconnectionInfo disconnectionInfo,
            List<MessageError> errors) {

        public Value(Metadata metadata, List<Message> messages, List<Status> statuses, List<Echo> messageEchoes) {
            this(metadata, messages, statuses, messageEchoes, null, null, null, null);
        }

        public Value(Metadata metadata, List<Message> messages, List<Status> statuses, List<Echo> messageEchoes,
                String event, DisconnectionInfo disconnectionInfo) {
            this(metadata, messages, statuses, messageEchoes, event, null, disconnectionInfo, null);
        }
    }

    /**
     * La cuenta de WhatsApp del negocio en los account_update de socio (PARTNER_REMOVED, PARTNER_ADDED...): en ellos
     * entry.id es la empresa del socio, no la cuenta. owner_business_id (la empresa del negocio) no se lee.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WabaInfo(@JsonProperty("waba_id") String wabaId) {
    }

    /** Por qué y quién desconectó el número (PARTNER_REMOVED): reason e initiated_by, tal como los da Meta. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DisconnectionInfo(String reason, @JsonProperty("initiated_by") String initiatedBy) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Metadata(@JsonProperty("phone_number_id") String phoneNumberId) {
    }

    /**
     * button: la pulsación de un botón de respuesta rápida de una plantilla (tipo button), con el payload que puso
     * el asistente al enviarla; su texto es el título del botón y no se lee. audio: la referencia del medio de un
     * audio. errors: los errores con los que llega el mensaje (por ejemplo, que Meta no pudo descargar el medio).
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Message(String from, String id, String timestamp, String type, Text text, Interactive interactive,
            Button button, Audio audio, List<MessageError> errors) {

        public Message(String from, String id, String timestamp, String type, Text text) {
            this(from, id, timestamp, type, text, null, null, null, null);
        }

        public Message(String from, String id, String timestamp, String type, Text text, Interactive interactive) {
            this(from, id, timestamp, type, text, interactive, null, null, null);
        }

        public Message(String from, String id, String timestamp, String type, Text text, Interactive interactive,
                Button button) {
            this(from, id, timestamp, type, text, interactive, button, null, null);
        }
    }

    /**
     * El medio de un audio: su id, su formato y si se grabó como nota de voz. La URL de descarga y el sha256 no se
     * leen: la URL se pide con el id cuando hace falta, y así ninguno de los dos puede acabar en un log.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Audio(String id, @JsonProperty("mime_type") String mimeType, Boolean voice) {
    }

    /** Un error de un mensaje entrante o del aviso. Solo el código: title, message y details no se leen. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MessageError(Integer code) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Button(String payload) {
    }

    /**
     * Pulsación de un botón (button_reply) o de una fila de lista (list_reply). Solo el id: el título repite
     * el texto que mandó el asistente y no hace falta.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Interactive(
            String type,
            @JsonProperty("button_reply") Reply buttonReply,
            @JsonProperty("list_reply") Reply listReply) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Reply(String id) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Text(String body) {
    }

    /**
     * Eco de un mensaje que el negocio envió desde su app (campo smb_message_echoes). Solo el cliente (to),
     * el id y la hora: el texto y el resto del contenido no se leen. from es el número del propio negocio.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Echo(String to, String id, String timestamp) {
    }

    /** Aviso de estado de un mensaje saliente. recipient_id (el teléfono) no se lee. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Status(String id, String status, String timestamp, Pricing pricing, List<StatusError> errors) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Pricing(Boolean billable, String category, String type) {
    }

    /** Solo el código: title y message pueden traer datos del mensaje. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StatusError(Integer code) {
    }
}
