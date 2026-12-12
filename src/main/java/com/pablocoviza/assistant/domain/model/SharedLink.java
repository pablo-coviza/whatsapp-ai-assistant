package com.pablocoviza.assistant.domain.model;

import java.util.Locale;

/**
 * Si un mensaje escrito es solo un enlace (un reel o una web compartidos, sin una palabra más), para que el aviso al
 * negocio lo diga («te ha mandado un enlace») en vez de hablar de una pregunta. Del mensaje solo sale un sí o un no:
 * ni el enlace ni el texto se guardan ni van al aviso. Solo cuenta lo que empieza por «http://», «https://» o «www.»:
 * así una frase con un punto en medio nunca pasa por un enlace. Palabra a palabra y sin expresiones regulares, para
 * que un mensaje hecho a mala idea no cueste más que leerlo.
 */
public final class SharedLink {

    private SharedLink() {
    }

    public static boolean isAll(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        for (String word : text.strip().split("\\s+")) {
            if (!isLink(word.toLowerCase(Locale.ROOT))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isLink(String word) {
        for (String start : new String[] {"https://", "http://", "www."}) {
            if (word.startsWith(start) && word.length() > start.length()) {
                return true;
            }
        }
        return false;
    }
}
