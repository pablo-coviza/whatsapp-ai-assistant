package com.pablocoviza.assistant.domain.agenda;

import java.text.Normalizer;
import java.util.Locale;

/** Texto para comparar palabras: minúsculas, sin tildes (la ñ pasa a n), solo letras, números y espacios simples. */
public final class PlainText {

    private PlainText() {
    }

    public static String normalize(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        String plain = Normalizer.normalize(lower, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return plain.replaceAll("[^a-z0-9]+", " ").strip();
    }
}
