package com.pablocoviza.assistant.domain.model;

import java.util.Locale;
import java.util.Objects;

/**
 * La referencia de un audio que llega por WhatsApp: el id del medio en Meta, su formato y si se grabó como nota de
 * voz. No lleva la URL ni el contenido: el audio se descarga con el id cuando hace falta. El id acaba en una URL de
 * Meta, así que solo se aceptan cifras. mimeType va en minúsculas, o vacío si Meta no lo dice.
 */
public record MediaRef(String id, String mimeType, boolean voice) {

    private static final int MAX_MIME_TYPE = 100;

    public MediaRef {
        Objects.requireNonNull(id, "id");
        if (!validId(id)) {
            throw new IllegalArgumentException("Id de medio no válido");
        }
        mimeType = mimeType == null || mimeType.length() > MAX_MIME_TYPE ? "" : mimeType.strip().toLowerCase(Locale.ROOT);
    }

    /** Solo cifras, y no más de 40: lo que cabe en un id de medio de Meta con margen. */
    public static boolean validId(String id) {
        return id != null && id.matches("[0-9]{1,40}");
    }

    /**
     * El id del medio no se escribe en logs: con él y el token del número se descarga el audio. El formato tampoco:
     * es un texto que viene de fuera.
     */
    @Override
    public String toString() {
        return "MediaRef[voice=" + voice + "]";
    }
}
