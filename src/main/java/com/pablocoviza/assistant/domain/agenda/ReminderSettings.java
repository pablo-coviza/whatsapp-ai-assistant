package com.pablocoviza.assistant.domain.agenda;

import java.time.Duration;
import java.time.LocalTime;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Los recordatorios de cita de un negocio (docs/recordatorios.md): la plantilla de utilidad aprobada en su cuenta
 * de WhatsApp, con la que se manda el recordatorio cuando la ventana de 24 h está cerrada, y su idioma (el mismo
 * código con el que se creó la plantilla, «es_ES»). El resto son reglas fijas: el día antes a las 18:00, hasta
 * tres horas de margen si el servicio no estaba, y solo citas pedidas con tiempo.
 */
public record ReminderSettings(String template, String language) {

    public static final String DEFAULT_LANGUAGE = "es_ES";
    /** Cuándo se manda: el día anterior a la cita, a esta hora del negocio. */
    public static final LocalTime HOUR = LocalTime.of(18, 0);
    /** Si a esa hora no se pudo, se intenta hasta tres horas después (las 21:00): nunca de noche. */
    public static final Duration WINDOW = Duration.ofHours(3);
    /** Una cita pedida con menos de 12 h de antelación no se recuerda: el cliente lo acaba de hacer. */
    public static final Duration MIN_NOTICE = Duration.ofHours(12);
    /** Tampoco si se pidió menos de 3 h antes de la hora del recordatorio: sería recordarle lo de hace un rato. */
    public static final Duration MIN_AFTER_BOOKING = Duration.ofHours(3);

    private static final Pattern NAME = Pattern.compile("[a-z0-9_]{1,512}");
    private static final Pattern LANGUAGE = Pattern.compile("[a-z]{2}(_[A-Z]{2})?");

    public ReminderSettings {
        Objects.requireNonNull(template, "template");
        language = language == null || language.isBlank() ? DEFAULT_LANGUAGE : language;
        if (!NAME.matcher(template).matches()) {
            throw new IllegalArgumentException("el nombre de la plantilla de recordatorio lleva minúsculas, cifras y guion bajo");
        }
        if (!LANGUAGE.matcher(language).matches()) {
            throw new IllegalArgumentException("el idioma de la plantilla es un código como es o es_ES");
        }
    }
}
