package com.pablocoviza.assistant.domain.model;

import java.time.Instant;
import java.util.Objects;

/**
 * Un mensaje que el negocio ha enviado a mano desde la app de WhatsApp Business
 * (o un dispositivo vinculado) a un cliente: el eco que Meta manda por el
 * webhook con coexistencia. Solo lleva el cliente y el id; el texto no se lee.
 * sentAt es el timestamp de Meta, o null si no se pudo leer.
 */
public record BusinessEcho(String messageId, String phoneNumberId, ContactId contact, Instant sentAt) {

    public BusinessEcho {
        Objects.requireNonNull(messageId, "messageId");
        Objects.requireNonNull(phoneNumberId, "phoneNumberId");
        Objects.requireNonNull(contact, "contact");
    }
}
