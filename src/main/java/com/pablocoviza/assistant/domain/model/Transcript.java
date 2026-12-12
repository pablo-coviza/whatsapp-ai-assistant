package com.pablocoviza.assistant.domain.model;

/**
 * Lo que se entendió de un audio: el texto (vacío si no se entendió nada), el idioma que detectó quien transcribe
 * («es-es», «ca-es»; null si no lo dice) y los segundos que factura. El texto es lo que dijo el cliente: no se
 * escribe en logs ni en eventos.
 */
public record Transcript(String text, String language, int billedSeconds) {

    public Transcript {
        text = text == null ? "" : text;
        if (billedSeconds < 0) {
            throw new IllegalArgumentException("Segundos facturados no válidos");
        }
    }

    /** El texto no se imprime: solo cuánto mide. */
    @Override
    public String toString() {
        return "Transcript[" + text.length() + " caracteres, " + language + ", " + billedSeconds + " s]";
    }
}
