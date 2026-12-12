package com.pablocoviza.assistant.domain.model;

/** Qué se hizo con un mensaje entrante. */
public sealed interface AttentionResult {

    record Replied(String provider) implements AttentionResult {
    }

    /** Respuesta fija sin IA: modelos caídos o tipo de mensaje que aún no se entiende. */
    record CannedReplied(String reason) implements AttentionResult {
    }

    record Silenced(String reason) implements AttentionResult {
    }

    /** La IA no contesta y se avisa al negocio para que conteste él. */
    record Delegated(String reason) implements AttentionResult {
    }

    record Ignored(String reason) implements AttentionResult {
    }

    /** Lo ha atendido la cita: un menú, una propuesta o su resultado, sin la IA. */
    record BookingReplied() implements AttentionResult {
    }
}
