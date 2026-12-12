package com.pablocoviza.assistant.application.service.booking;

import com.pablocoviza.assistant.domain.agenda.PlainText;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Las palabras que el código reconoce sin IA (docs/agenda-citas.md, 3.1 y 13): el «sí» suelto y el texto del
 * modelo que afirma una cita. Lo que pide el cliente lo entiende BookingRequestParser.
 */
final class BookingIntent {

    private static final Set<String> YES = Set.of("si", "vale", "ok", "okay", "okey", "confirmo", "confirmar",
            "confirma", "confirmada", "perfecto", "de acuerdo", "adelante", "si por favor", "si gracias", "vale gracias",
            "reservala", "reservamela", "si reservala", "si confirmo", "dale");

    /**
     * Frases con las que el modelo afirmaría una cita hecha, cambiada o cancelada. Solo el código lo puede
     * decir, tras la relectura (I4). Es una lista, no un validador: la red de verdad es que el modelo no ve
     * la agenda ni tiene herramientas.
     */
    private static final List<Pattern> CLAIMS = List.of(
            Pattern.compile("\\b(te|os|le|les|la|lo)\\s+(he|hemos|ha|han)\\s+(reservado|apuntado|anotado|cogido|agendado"
                    + "|cancelado|anulado|cambiado|movido|confirmado)\\b"),
            Pattern.compile("\\b(tu|su|vuestra|la)\\s+cita\\s+(ya\\s+)?(esta|queda|ha\\s+quedado|quedo)\\s+(reservada|confirmada"
                    + "|cancelada|anulada|cambiada|movida|apuntada|hecha|registrada)\\b"),
            Pattern.compile("\\bcita\\s+(reservada|confirmada|cancelada|anulada|cambiada|apuntada|registrada)\\b"),
            Pattern.compile("\\b(queda|quedas|estas|esta)\\s+(reservado|reservada|apuntado|apuntada|confirmado|confirmada)\\b"),
            Pattern.compile("\\b(te|os)\\s+esperamos\\s+(el|este|esta|hoy|manana|pasado|a\\s+las|a\\s+la)\\b"),
            Pattern.compile("^\\W*(hecho|listo|reservado|confirmado|apuntado)\\b"));

    private BookingIntent() {
    }

    /** Un «sí» suelto: nunca ejecuta; si hay una propuesta abierta, se le vuelven a dar los botones. */
    static boolean isYes(String normalized) {
        return YES.contains(normalized);
    }

    /** Si el texto del modelo afirma una cita. */
    static boolean claimsBooking(String aiText) {
        String t = normalize(aiText);
        return CLAIMS.stream().anyMatch(p -> p.matcher(t).find());
    }

    /** Minúsculas, sin tildes, solo letras, números y espacios simples. */
    static String normalize(String text) {
        return PlainText.normalize(text);
    }
}
