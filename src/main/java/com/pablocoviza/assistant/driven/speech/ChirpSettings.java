package com.pablocoviza.assistant.driven.speech;

import java.time.Duration;
import java.util.List;

/**
 * La llamada a Chirp 3 (docs/voz/02-adr-transcripcion.md, «Decisión»). baseUrl: el punto de la multirregión eu
 * (https://eu-speech.googleapis.com). project: el proyecto de Google Cloud. languages: los idiomas que puede
 * detectar, por orden, dos como mucho: con tres fallaron todas las notas de voz en producción el 12/12/2026. La pareja
 * principal es castellano e inglés (decidido por Pablo el 12/12/2026); valenciano y castellano queda para quien ya
 * escribe en valenciano. timeout: lo que se espera a cada llamada.
 */
public record ChirpSettings(String baseUrl, String project, List<String> languages, Duration timeout) {

    public static final String DEFAULT_BASE_URL = "https://eu-speech.googleapis.com";
    /** La pareja principal: la misma del micrófono de la web, probada en producción. */
    public static final List<String> DEFAULT_LANGUAGES = List.of("es-ES", "en-US");
    /**
     * La de quien ya escribe en valenciano, con el valenciano delante: en el banco de noviembre dio por castellano el
     * 3,9 % de los audios en catalán o valenciano, frente al 9,4 % con el castellano delante. Rompe una entidad del
     * castellano («A2»), y por eso no fue la de todos; aquí solo la usa quien escribe en valenciano.
     */
    public static final List<String> VALENCIAN_LANGUAGES = List.of("ca-ES", "es-ES");
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(8);
    /** Más idiomas en una llamada no están probados, y la vez que se intentó no se transcribió nada. */
    static final int MAX_LANGUAGES = 2;

    public ChirpSettings {
        languages = languages == null ? List.of() : List.copyOf(languages);
        if (baseUrl == null || baseUrl.isBlank() || project == null || !project.matches("[a-z][a-z0-9-]{4,28}[a-z0-9]")
                || languages.isEmpty() || languages.size() > MAX_LANGUAGES || languages.stream().anyMatch(l -> !l.matches("[a-z]{2,3}-[A-Z]{2}"))
                || timeout == null || !timeout.isPositive()) {
            throw new IllegalArgumentException("Ajustes de Chirp 3 no válidos");
        }
    }
}
