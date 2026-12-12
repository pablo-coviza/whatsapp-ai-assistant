package com.pablocoviza.assistant.domain.model;

import java.util.List;
import java.util.Objects;

/**
 * Una plantilla aprobada de WhatsApp, para escribir al cliente con la ventana de 24 h cerrada: su nombre, su
 * idioma (el mismo código con el que se creó), los textos de las variables del cuerpo, por orden, y lo que
 * devuelve cada botón de respuesta rápida al pulsarlo (payload, hasta 128 caracteres; Meta lo manda de vuelta
 * en un mensaje de tipo button). Los límites son los de la Cloud API, leídos el 26/10/2026.
 */
public record TemplateMessage(String name, String language, List<String> bodyParams, List<String> quickReplyPayloads) {

    public static final int MAX_PAYLOAD = 128;
    public static final int MAX_BUTTONS = 10;

    public TemplateMessage {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(language, "language");
        bodyParams = List.copyOf(bodyParams);
        quickReplyPayloads = List.copyOf(quickReplyPayloads);
        if (name.isBlank() || language.isBlank()) {
            throw new IllegalArgumentException("Plantilla sin nombre o sin idioma");
        }
        if (bodyParams.stream().anyMatch(String::isBlank)) {
            throw new IllegalArgumentException("Una variable de la plantilla está vacía");
        }
        if (quickReplyPayloads.size() > MAX_BUTTONS
                || quickReplyPayloads.stream().anyMatch(p -> p.isEmpty() || p.length() > MAX_PAYLOAD)) {
            throw new IllegalArgumentException("Botones de la plantilla fuera de los límites de Meta");
        }
    }

    /** Sin las variables: pueden llevar el nombre de un servicio, pero nunca texto del cliente ni su teléfono. */
    @Override
    public String toString() {
        return "TemplateMessage[" + name + ", " + language + "]";
    }
}
