package com.pablocoviza.assistant.domain.model;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Una pregunta que el asistente no supo contestar y pasó al negocio («lo consulto y te digo», T3), para que el negocio
 * la vea y la conteste desde su panel (docs/panel-negocio.md). Lleva el teléfono del cliente (en Firestore, cifrado)
 * para poder mandarle la respuesta, y las tres últimas cifras para enseñarlas; nunca el texto de lo que preguntó
 * (eso vive solo en la memoria de 24 h).
 */
public record PendingQuestion(String id, BusinessId business, ContactPseudonym contact, String hint, ContactId phone,
        Instant askedAt, Status status) {

    public enum Status { PENDIENTE, CONTESTADA, CERRADA }

    /** Lo que se guarda una consulta: una semana. */
    public static final Duration RETENTION = Duration.ofDays(7);

    public PendingQuestion {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(business, "business");
        Objects.requireNonNull(contact, "contact");
        Objects.requireNonNull(phone, "phone");
        Objects.requireNonNull(askedAt, "askedAt");
        Objects.requireNonNull(status, "status");
        hint = hint == null ? "" : hint;
    }

    public PendingQuestion with(Status status) {
        return new PendingQuestion(id, business, contact, hint, phone, askedAt, status);
    }

    /** Sin el teléfono. */
    @Override
    public String toString() {
        return "PendingQuestion[" + id + ", " + business + ", " + status + "]";
    }
}
