package com.pablocoviza.assistant.domain.model;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Un trozo de lo que dijo un cliente en una nota de voz, para el correo al negocio (docs/voz/03-diseno.md, 3.12): en
 * una sola línea, recortado a MAX_CHARS y sin nada que parezca un enlace o una dirección de correo, para que el negocio
 * no pueda pulsar algo que haya dictado un cliente. Solo va en el cuerpo de ese correo: no se imprime (toString), así
 * que no acaba en un log ni en un evento.
 */
public record Excerpt(String text) {

    public static final int MAX_CHARS = 300;

    private static final String REMOVED = "[enlace quitado]";
    /**
     * Lo que un programa de correo convertiría en enlace: algo con «://», lo que empieza por «www.», una dirección de
     * correo, un dominio (letras, punto y una terminación de dos letras o más, pegados), el mismo dominio todo en
     * mayúsculas o con una terminación conocida escrita de cualquier manera («Banco.Com»), y una dirección de cuatro
     * números con puntos. «17.30», «12.50» y «10.4.1» no lo son; «Vale.Gracias» tampoco: tras el punto hay una
     * mayúscula y «gracias» no es una terminación de dominio.
     */
    private static final Pattern LINK = Pattern.compile(
            "\\S*://\\S*|\\bwww\\.\\S+|\\S*@\\S*"
                    + "|[\\p{L}\\p{N}-]+(?:\\.[\\p{L}\\p{N}-]+)*\\.\\p{Ll}{2,}(?:/\\S*)?"
                    + "|[\\p{Lu}\\p{N}-]+(?:\\.[\\p{Lu}\\p{N}-]+)*\\.\\p{Lu}{2,}(?![\\p{L}\\p{N}])(?:/\\S*)?"
                    + "|[\\p{L}\\p{N}-]+(?:\\.[\\p{L}\\p{N}-]+)*\\.(?i:com|net|org|info|io|eu|cat|app|dev|xyz|online|site|shop|top|link|click)"
                    + "(?![\\p{L}\\p{N}])(?:/\\S*)?"
                    + "|(?<![\\p{N}.])\\d{1,3}(?:\\.\\d{1,3}){3}(?![\\p{N}]|\\.\\d)(?::\\d+)?(?:/\\S*)?");

    public Excerpt {
        if (text == null || text.isBlank() || text.length() > MAX_CHARS) {
            throw new IllegalArgumentException("Extracto no válido");
        }
    }

    /** El extracto de esa transcripción; vacío si no hay nada que enseñar. */
    public static Optional<Excerpt> of(String transcript) {
        if (transcript == null) {
            return Optional.empty();
        }
        String line = LINK.matcher(transcript.replaceAll("[\\s\\p{Cntrl}]+", " ").strip()).replaceAll(REMOVED);
        if (line.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new Excerpt(line.length() <= MAX_CHARS ? line : line.substring(0, MAX_CHARS - 1).stripTrailing() + "…"));
    }

    /** El texto no se imprime. */
    @Override
    public String toString() {
        return "Excerpt[" + text.length() + " caracteres]";
    }
}
