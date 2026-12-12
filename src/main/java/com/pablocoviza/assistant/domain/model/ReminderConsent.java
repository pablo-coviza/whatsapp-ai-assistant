package com.pablocoviza.assistant.domain.model;

import java.time.Instant;
import java.util.Objects;

/**
 * Lo que el cliente contestó a «¿te lo recuerdo el día antes?»: sí o no, con qué versión del texto se le
 * preguntó y cuándo (la prueba del permiso, sin el texto que escribió él). BAJA lo pone a no.
 */
public record ReminderConsent(boolean reminders, String textVersion, Instant at) {

    public ReminderConsent {
        Objects.requireNonNull(textVersion, "textVersion");
        Objects.requireNonNull(at, "at");
    }
}
