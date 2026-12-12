package com.pablocoviza.assistant.domain.model;

import java.time.Instant;
import java.util.Objects;

/**
 * Aviso de estado de Meta sobre un mensaje que mandó el asistente. No lleva
 * el teléfono del cliente (recipient_id): no se lee del webhook. outgoingWamid
 * es el id del mensaje saliente y nunca va a un log. timestamp, errorCode y
 * los campos de pricing son null si Meta no los manda; category y priceType
 * van tal cual los manda Meta, en minúsculas.
 */
public record DeliveryStatus(
        String phoneNumberId,
        String outgoingWamid,
        State state,
        Instant timestamp,
        Integer errorCode,
        Boolean billable,
        String category,
        String priceType) {

    public enum State { SENT, DELIVERED, READ, FAILED }

    public DeliveryStatus {
        Objects.requireNonNull(phoneNumberId, "phoneNumberId");
        Objects.requireNonNull(outgoingWamid, "outgoingWamid");
        Objects.requireNonNull(state, "state");
    }
}
