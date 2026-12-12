package com.pablocoviza.assistant.application.settings;

import java.time.Duration;
import java.util.Objects;

/**
 * La memoria de 24 h con cada contacto de WhatsApp. retention: cuánto se recuerda (24 h como mucho: es lo que
 * se le dice al cliente). maxTurns: cuántos turnos van a la IA y se guardan. maxTurnChars: a cuánto se recorta
 * cada uno. Con retention a cero no se recuerda nada.
 */
public record ConversationSettings(Duration retention, int maxTurns, int maxTurnChars) {

    public static final Duration MAX_RETENTION = Duration.ofHours(24);
    public static final ConversationSettings OFF = new ConversationSettings(Duration.ZERO, 8, 600);

    public ConversationSettings {
        Objects.requireNonNull(retention, "retention");
        if (retention.isNegative() || retention.compareTo(MAX_RETENTION) > 0 || maxTurns < 1 || maxTurns > 40
                || maxTurnChars < 20) {
            throw new IllegalArgumentException("Ajustes de la memoria no válidos");
        }
    }

    public boolean enabled() {
        return retention.isPositive();
    }
}
