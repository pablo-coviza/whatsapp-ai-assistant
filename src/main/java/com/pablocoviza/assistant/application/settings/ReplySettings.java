package com.pablocoviza.assistant.application.settings;

import java.time.Duration;
import java.util.Objects;

/**
 * maxOutputTokens y shortMaxOutputTokens: longitud normal y con presupuesto agotado.
 * unsupportedTypeReply: respuesta fija a audios y otros tipos que aún no se entienden.
 * window: edad máxima de un mensaje, desde su timestamp de Meta, para contestarle.
 * Va por debajo de las 24 h de WhatsApp para no contestar fuera de la ventana.
 * aiNotice: aviso de IA (I14) delante de la primera respuesta a cada contacto;
 * {negocio} se cambia por el nombre del negocio. Null, sin aviso.
 * delayApology y delayApologyAfter: disculpa delante de la respuesta si el
 * mensaje lleva esperando ese tiempo o más. Null, sin disculpa.
 * handoffReply: lo que se contesta a quien pide una persona o escribe con malas formas (HandoffDetector),
 * antes de callarse con él; handoffReplyComplaint, a quien se queja; handoffReplyHealth, a quien escribe un tema
 * de salud. En los tres, {negocio} se cambia por el nombre del negocio y {cuando} por antes de qué hora le
 * escribe una persona según el horario de la ficha (« Te escriben hoy antes de las 14:00.», con su espacio delante),
 * o por nada si la ficha no tiene horario.
 * unknownReply: la respuesta prudente cuando la IA no lo sabe ([NO_SE]) o el
 * validador (ReplyGuard) ha parado su respuesta dos veces; el asistente se
 * calla después, como con PERSONA.
 * agendaDownReply: lo que se contesta a un mensaje o pulsación de cita cuando
 * la agenda falla; {negocio} se cambia por el nombre del negocio.
 * handoffReplyHealthNoApp: lo que se contesta a un tema de salud en un negocio sin app (21/11/2026): no tiene dónde
 * contestarle, así que el asistente no se calla y le dice que lo hable con el negocio; {negocio}, su nombre.
 */
public record ReplySettings(
        int maxOutputTokens,
        int shortMaxOutputTokens,
        String unsupportedTypeReply,
        Duration window,
        String aiNotice,
        String delayApology,
        Duration delayApologyAfter,
        String handoffReply,
        String unknownReply,
        String handoffReplyComplaint,
        String handoffReplyHealth,
        String agendaDownReply,
        String handoffReplyHealthNoApp) {

    public static final String DEFAULT_HANDOFF_REPLY = "Vale. Le paso tu mensaje a {negocio} para que te conteste"
            + " una persona.{cuando} Hasta entonces no te contesto yo por aquí.";
    public static final String DEFAULT_UNKNOWN_REPLY = "Esto no lo sé seguro y prefiero no inventármelo. Se lo paso"
            + " a {negocio} para que te conteste una persona por aquí.";
    public static final String DEFAULT_HANDOFF_REPLY_COMPLAINT = "Siento que haya pasado eso. Le paso tu mensaje a"
            + " {negocio} para que lo mire una persona y te conteste.{cuando} Hasta entonces no te contesto yo por aquí.";
    public static final String DEFAULT_HANDOFF_REPLY_HEALTH = "Esto es mejor que te lo conteste una persona de {negocio},"
            + " no yo.{cuando} Hasta entonces no te contesto yo por aquí.";
    public static final String DEFAULT_AGENDA_DOWN_REPLY = "Ahora mismo no puedo mirar la agenda de {negocio}. Prueba"
            + " otra vez en unos minutos o, si te corre prisa, escribe PERSONA y te contesta alguien del negocio.";
    public static final String DEFAULT_HANDOFF_REPLY_HEALTH_NO_APP = "Esto es mejor que lo hables con una persona de"
            + " {negocio}, en el local o por teléfono. Para lo demás, sigo aquí.";

    public ReplySettings {
        Objects.requireNonNull(unsupportedTypeReply, "unsupportedTypeReply");
        Objects.requireNonNull(window, "window");
        aiNotice = blankToNull(aiNotice);
        delayApology = blankToNull(delayApology);
        handoffReply = blankToNull(handoffReply) == null ? DEFAULT_HANDOFF_REPLY : handoffReply;
        handoffReplyComplaint = blankToNull(handoffReplyComplaint) == null
                ? DEFAULT_HANDOFF_REPLY_COMPLAINT : handoffReplyComplaint;
        handoffReplyHealth = blankToNull(handoffReplyHealth) == null ? DEFAULT_HANDOFF_REPLY_HEALTH : handoffReplyHealth;
        unknownReply = blankToNull(unknownReply) == null ? DEFAULT_UNKNOWN_REPLY : unknownReply;
        agendaDownReply = blankToNull(agendaDownReply) == null ? DEFAULT_AGENDA_DOWN_REPLY : agendaDownReply;
        handoffReplyHealthNoApp = blankToNull(handoffReplyHealthNoApp) == null
                ? DEFAULT_HANDOFF_REPLY_HEALTH_NO_APP : handoffReplyHealthNoApp;
        if (maxOutputTokens <= 0 || shortMaxOutputTokens <= 0 || shortMaxOutputTokens > maxOutputTokens
                || !window.isPositive() || window.compareTo(Duration.ofHours(24)) >= 0
                || (delayApology != null && (delayApologyAfter == null || !delayApologyAfter.isPositive()))) {
            throw new IllegalArgumentException("Ajustes de respuesta no válidos");
        }
    }

    public ReplySettings(int maxOutputTokens, int shortMaxOutputTokens, String unsupportedTypeReply, Duration window,
            String aiNotice, String delayApology, Duration delayApologyAfter, String handoffReply, String unknownReply,
            String handoffReplyComplaint, String handoffReplyHealth, String agendaDownReply) {
        this(maxOutputTokens, shortMaxOutputTokens, unsupportedTypeReply, window, aiNotice, delayApology,
                delayApologyAfter, handoffReply, unknownReply, handoffReplyComplaint, handoffReplyHealth, agendaDownReply,
                null);
    }

    public ReplySettings(int maxOutputTokens, int shortMaxOutputTokens, String unsupportedTypeReply, Duration window) {
        this(maxOutputTokens, shortMaxOutputTokens, unsupportedTypeReply, window, null, null, null, null, null, null, null, null);
    }

    public ReplySettings(int maxOutputTokens, int shortMaxOutputTokens, String unsupportedTypeReply, Duration window,
            String aiNotice, String delayApology, Duration delayApologyAfter) {
        this(maxOutputTokens, shortMaxOutputTokens, unsupportedTypeReply, window, aiNotice, delayApology,
                delayApologyAfter, null, null, null, null, null);
    }

    public ReplySettings(int maxOutputTokens, int shortMaxOutputTokens, String unsupportedTypeReply, Duration window,
            String aiNotice, String delayApology, Duration delayApologyAfter, String handoffReply) {
        this(maxOutputTokens, shortMaxOutputTokens, unsupportedTypeReply, window, aiNotice, delayApology,
                delayApologyAfter, handoffReply, null, null, null, null);
    }

    public ReplySettings(int maxOutputTokens, int shortMaxOutputTokens, String unsupportedTypeReply, Duration window,
            String aiNotice, String delayApology, Duration delayApologyAfter, String handoffReply, String unknownReply) {
        this(maxOutputTokens, shortMaxOutputTokens, unsupportedTypeReply, window, aiNotice, delayApology,
                delayApologyAfter, handoffReply, unknownReply, null, null, null);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
