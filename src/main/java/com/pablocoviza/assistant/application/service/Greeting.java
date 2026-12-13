package com.pablocoviza.assistant.application.service;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * El saludo con que el cliente abre su mensaje y el saludo corto con que se le contesta («Hola, ¿tenéis hueco
 * mañana?» recibe «¡Hola!» y después la tarjeta de la cita). Si el cliente no saluda, no se le añade nada. Es puro y
 * no guarda ni registra el texto.
 *
 * <p>Solo cuenta un saludo al principio del mensaje y con algo más detrás: un mensaje que es solo «Hola» lo atiende
 * la IA (que saluda y se presenta), y «quiero decir hola a Marc» no saluda a nadie. Sin tildes ni mayúsculas, con o
 * sin signos. «Qué tal» solo saluda si cierra la frase («¿Qué tal?», «Qué tal, quería cita») o va con «estás»,
 * «estáis», «va todo»…: «¿Qué tal si me paso mañana a las 6?» es una propuesta, no un saludo. También en inglés
 * (12/12/2026): «Hello», «Hi» y «Good morning» se contestan en inglés; «Hi ha lloc demà?» es valenciano y no saluda.
 */
public final class Greeting {

    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern WORD_CHAR = Pattern.compile("[a-z0-9]");
    /**
     * Un saludo al principio, tras cualquier signo o emoji; de más específico a menos para que «buenas tardes» no se
     * quede en «buenas». Sobre el texto sin tildes y en minúsculas.
     */
    private static final Pattern LEADING = Pattern.compile("[^a-z0-9]*(?:"
            + "(?<day>buenos\\s+dias|buen\\s+dia)"
            + "|(?<afternoon>buenas\\s+tardes)"
            + "|(?<night>buenas\\s+noches)"
            + "|(?<buenas>buenas)"
            + "|(?<gmorning>good\\s+morning)"
            + "|(?<gafternoon>good\\s+afternoon)"
            + "|(?<gevening>good\\s+evening)"
            + "|(?<hi>hello+|hi+(?!\\s+ha))"
            + "|(?<hello>hola+|holi+s?|hey+|ey+|saludos"
            + "|que\\s+tal(?:\\s+(?:estas|estais|andas|vais|va|todo))*(?=\\s*(?:[?!,.;:]|$)))"
            + ")(?![a-z0-9])");

    private Greeting() {
    }

    /**
     * El saludo corto con que se contesta si el mensaje empieza saludando y además dice algo; vacío si no saluda, si
     * saluda en medio del texto o si el mensaje es solo el saludo. Con varios («Hola, buenas tardes»), el primero.
     */
    public static Optional<String> replyTo(String text) {
        return parse(text).reply();
    }

    /**
     * El mensaje sin los saludos del principio, sin tildes y en minúsculas, para comparar palabras (HandoffDetector);
     * el mismo texto si no empieza saludando. Vacío si era solo el saludo.
     */
    static String withoutGreeting(String text) {
        return parse(text).rest();
    }

    private record Parsed(Optional<String> reply, String rest) {
    }

    private static Parsed parse(String text) {
        if (text == null) {
            return new Parsed(Optional.empty(), "");
        }
        String folded = MARKS.matcher(Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD))
                .replaceAll("");
        String reply = null;
        int from = 0;
        Matcher greeting = LEADING.matcher(folded);
        while (greeting.region(from, folded.length()).lookingAt()) {
            if (reply == null) {
                reply = replyOf(greeting);
            }
            from = greeting.end();
        }
        String rest = folded.substring(from);
        if (reply == null) {
            return new Parsed(Optional.empty(), folded);
        }
        return new Parsed(WORD_CHAR.matcher(rest).find() ? Optional.of(reply) : Optional.empty(), rest);
    }

    private static String replyOf(Matcher greeting) {
        if (greeting.group("day") != null) {
            return "¡Buenos días!";
        }
        if (greeting.group("afternoon") != null) {
            return "¡Buenas tardes!";
        }
        if (greeting.group("night") != null) {
            return "¡Buenas noches!";
        }
        if (greeting.group("gmorning") != null) {
            return "Good morning!";
        }
        if (greeting.group("gafternoon") != null) {
            return "Good afternoon!";
        }
        if (greeting.group("gevening") != null) {
            return "Good evening!";
        }
        if (greeting.group("hi") != null) {
            return "Hi!";
        }
        return greeting.group("buenas") != null ? "¡Buenas!" : "¡Hola!";
    }
}
