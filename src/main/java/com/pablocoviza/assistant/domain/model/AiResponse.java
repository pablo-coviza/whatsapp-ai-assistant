package com.pablocoviza.assistant.domain.model;

import java.util.Objects;

/**
 * provider es el nombre del proveedor que contestó, para el registro de costes.
 * servedModel y stopReason son null si el proveedor no los da.
 */
public record AiResponse(String text, String provider, TokenUsage usage, String servedModel, AiStopReason stopReason) {

    public AiResponse {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(usage, "usage");
    }

    public AiResponse(String text, String provider, TokenUsage usage) {
        this(text, provider, usage, null, null);
    }
}
