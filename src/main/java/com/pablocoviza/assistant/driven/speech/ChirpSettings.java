package com.pablocoviza.assistant.driven.speech;

import java.time.Duration;
import java.util.List;

/**
 * La llamada a Chirp 3 (docs/voz/02-adr-transcripcion.md, «Decisión»). baseUrl: el punto de la multirregión eu
 * (https://eu-speech.googleapis.com). project: el proyecto de Google Cloud. languages: los idiomas que puede
 * detectar, por orden (es-ES y ca-ES: el orden que mejor salió en el banco de pruebas). timeout: lo que se espera a
 * cada llamada.
 */
public record ChirpSettings(String baseUrl, String project, List<String> languages, Duration timeout) {

    public static final String DEFAULT_BASE_URL = "https://eu-speech.googleapis.com";
    public static final List<String> DEFAULT_LANGUAGES = List.of("es-ES", "ca-ES");
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(8);

    public ChirpSettings {
        languages = languages == null ? List.of() : List.copyOf(languages);
        if (baseUrl == null || baseUrl.isBlank() || project == null || !project.matches("[a-z][a-z0-9-]{4,28}[a-z0-9]")
                || languages.isEmpty() || languages.stream().anyMatch(l -> !l.matches("[a-z]{2,3}-[A-Z]{2}"))
                || timeout == null || !timeout.isPositive()) {
            throw new IllegalArgumentException("Ajustes de Chirp 3 no válidos");
        }
    }
}
