package com.pablocoviza.assistant.driving.web;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Lo que manda el micrófono del chat de la web: conversacion, el UUID de la pestaña; audio, lo grabado, en base64;
 * tipo, el tipo que dice el navegador («audio/webm;codecs=opus»); duracion_ms, lo que dice que dura.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record WebChatAudioBody(String conversacion, String audio, String tipo, Long duracion_ms) {

    /** El audio no se imprime. */
    @Override
    public String toString() {
        return "WebChatAudioBody[" + (audio == null ? 0 : audio.length()) + " caracteres de audio]";
    }
}
