package com.pablocoviza.assistant.domain.model;

import java.util.Objects;

public record AiRequest(String instructions, String customerMessage, int maxOutputTokens) {

    public AiRequest {
        Objects.requireNonNull(instructions, "instructions");
        Objects.requireNonNull(customerMessage, "customerMessage");
        if (maxOutputTokens <= 0) {
            throw new IllegalArgumentException("maxOutputTokens debe ser positivo");
        }
    }
}
