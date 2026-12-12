package com.pablocoviza.assistant.driving.panel;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Lo que manda la página del panel en cada POST (docs/panel-negocio.md, 3). Lo que sobra se ignora. */
final class PanelBodies {

    private PanelBodies() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Link(String correo) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Session(String enlace) {
    }

    /** desde y hasta: fecha y hora del negocio sin zona («2026-10-28T11:00»); motivo: hueco, cierre o vacaciones. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Block(String profesional, String desde, String hasta, String motivo) {
    }

    /** O callado_hasta (fecha y hora del negocio) o activo: true. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Assistant(@JsonProperty("callado_hasta") String calladoHasta, Boolean activo) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Exclude(String telefono) {
    }

    /** texto: la respuesta al cliente; aprender: si se guarda, con pregunta (en palabras del negocio). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Answer(String texto, Boolean aprender, String pregunta) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Learned(String pregunta, String respuesta) {
    }
}
