package com.pablocoviza.assistant.driving.web;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

/**
 * Lo que manda el chat de la web: conversacion, el UUID de la pestaña; mensaje, lo que ha escrito; historial,
 * lo hablado antes (de: «visitante» o «asistente»), del más antiguo al más nuevo.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record WebChatBody(String conversacion, String mensaje, List<Turno> historial) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Turno(String de, String texto) {
    }
}
