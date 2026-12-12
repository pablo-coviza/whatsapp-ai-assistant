package com.pablocoviza.assistant.domain.model;

/** Motivo de parada del modelo, normalizado entre proveedores. */
public enum AiStopReason {
    END_TURN, MAX_TOKENS, REFUSAL, TOOL_USE, STOP_SEQUENCE, PAUSE_TURN, STOP, SAFETY, OTRO
}
