package com.pablocoviza.assistant.domain.model;

import java.time.Instant;
import java.util.Objects;

/**
 * Mensaje que llega por el webhook. messageId es el wamid de Meta y sirve para
 * descartar reenvíos. text va vacío en audios, pulsaciones y tipos no soportados.
 * sentAt es el timestamp de Meta, o null si no se pudo leer. choice: en una
 * pulsación (INTERACTIVE), el id del botón o de la fila y si era un botón o una
 * lista; null en lo demás. Ese id lo manda el cliente: no se fía. media: en un
 * audio (AUDIO), la referencia del medio, o null si no vino o no vale; null en
 * lo demás. mediaFailed: el mensaje llegó con el error 131052 (Meta no pudo
 * descargar el medio que mandó el cliente), sea del tipo que sea. origin: AUDIO
 * si el texto es la transcripción de una nota de voz; TEXT en todo lo demás.
 */
public record IncomingMessage(
        String messageId,
        String phoneNumberId,
        ContactId contact,
        MessageType type,
        String text,
        Instant sentAt,
        Choice choice,
        MediaRef media,
        boolean mediaFailed,
        Origin origin) {

    /** De dónde sale el texto del mensaje: lo escribió el cliente o es la transcripción de su nota de voz. */
    public enum Origin { TEXT, AUDIO }

    public IncomingMessage {
        Objects.requireNonNull(messageId, "messageId");
        Objects.requireNonNull(phoneNumberId, "phoneNumberId");
        Objects.requireNonNull(contact, "contact");
        Objects.requireNonNull(type, "type");
        text = text == null ? "" : text;
        origin = origin == null ? Origin.TEXT : origin;
        if (choice != null && type != MessageType.INTERACTIVE) {
            throw new IllegalArgumentException("Solo una pulsación lleva el id de un botón o de una fila");
        }
        if (media != null && type != MessageType.AUDIO) {
            throw new IllegalArgumentException("Solo un audio lleva la referencia de un medio");
        }
    }

    public IncomingMessage(String messageId, String phoneNumberId, ContactId contact, MessageType type, String text,
            Instant sentAt) {
        this(messageId, phoneNumberId, contact, type, text, sentAt, null, null, false, Origin.TEXT);
    }

    public IncomingMessage(String messageId, String phoneNumberId, ContactId contact, MessageType type, String text,
            Instant sentAt, Choice choice) {
        this(messageId, phoneNumberId, contact, type, text, sentAt, choice, null, false, Origin.TEXT);
    }

    public IncomingMessage(String messageId, String phoneNumberId, ContactId contact, MessageType type, String text,
            Instant sentAt, Choice choice, MediaRef media, boolean mediaFailed) {
        this(messageId, phoneNumberId, contact, type, text, sentAt, choice, media, mediaFailed, Origin.TEXT);
    }

    /**
     * Este mismo mensaje, ya transcrito: un texto con lo que dijo el cliente y origen AUDIO. Desde aquí se atiende
     * como un mensaje escrito; la referencia del medio ya no hace falta.
     */
    public IncomingMessage transcribed(String transcript) {
        return new IncomingMessage(messageId, phoneNumberId, contact, MessageType.TEXT, transcript, sentAt, null, null,
                false, Origin.AUDIO);
    }

    public boolean fromAudio() {
        return origin == Origin.AUDIO;
    }

    /** El texto puede ser lo que dijo el cliente en un audio: no se imprime, solo cuánto mide. */
    @Override
    public String toString() {
        return "IncomingMessage[" + type + ", " + origin + ", " + text.length() + " caracteres]";
    }

    /** Lo que pulsó el cliente: el id que mandó el asistente y de dónde sale. */
    public record Choice(String id, Source source) {

        /** TEMPLATE: el botón de respuesta rápida de una plantilla (mensaje de tipo button, con su payload). */
        public enum Source { BUTTON, LIST, TEMPLATE }

        public Choice {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(source, "source");
        }

        /** El id puede venir de cualquier cliente de WhatsApp: no se escribe en logs. */
        @Override
        public String toString() {
            return "Choice[" + source + "]";
        }
    }
}
