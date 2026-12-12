package com.pablocoviza.assistant.application.settings;

import java.math.BigDecimal;
import java.time.Duration;

/**
 * Las notas de voz entrantes (docs/voz/03-diseno.md). enabled: el interruptor general (ASSISTANT_VOICE_ENABLED),
 * apagado por defecto; apagado, un audio y un medio que Meta no pudo descargar siguen exactamente el camino de
 * siempre. texts: lo que se contesta en cada caso (apartado 4). limits: los topes y las esperas de la etapa de voz.
 */
public record VoiceSettings(boolean enabled, Texts texts, Limits limits) {

    public static final VoiceSettings OFF = new VoiceSettings(false, null, null);

    public VoiceSettings {
        texts = texts == null ? Texts.DEFAULT : texts;
        limits = limits == null ? Limits.DEFAULT : limits;
    }

    /** Encendidas, con los textos y los límites por defecto. */
    public static VoiceSettings on() {
        return new VoiceSettings(true, null, null);
    }

    public VoiceSettings withLimits(Limits limits) {
        return new VoiceSettings(enabled, texts, limits);
    }

    /**
     * Los textos fijos, aprobados por Pablo el 12/11/2026 (apartado 4). mediaFailed: Meta no pudo descargar algo que
     * no es un audio (131052). audioFailed: no se pudo descargar o transcribir. audioTooLong: dura o pesa más del
     * tope; audioTooLongDemo, lo mismo en una demo, con su tope. audioUnclear: no se entendió, la primera vez.
     * audioCap: tope de audio del contacto o de la demo. audioUnavailable: otro formato, tope mensual de voz o
     * fallo del almacén. audioUnsubscribe: pidió la baja de los recordatorios en un audio. Vacío, el de por defecto.
     */
    public record Texts(String mediaFailed, String audioFailed, String audioTooLong, String audioTooLongDemo,
            String audioUnclear, String audioCap, String audioUnavailable, String audioUnsubscribe) {

        public static final Texts DEFAULT = new Texts(null, null, null, null, null, null, null, null);

        public Texts {
            mediaFailed = or(mediaFailed, "No he podido abrir lo que me has mandado. ¿Me lo reenvías o me lo escribes?");
            audioFailed = or(audioFailed, "No he podido escuchar tu audio. ¿Me lo reenvías o me lo escribes?");
            audioTooLong = or(audioTooLong, "Tu audio es largo y no puedo escucharlo entero. ¿Me lo mandas en un audio de"
                    + " menos de un minuto o me lo escribes?");
            audioTooLongDemo = or(audioTooLongDemo, "Tu audio es largo y no puedo escucharlo entero. ¿Me lo mandas en un"
                    + " audio de menos de 30 segundos o me lo escribes?");
            audioUnclear = or(audioUnclear, "No estoy seguro de haberte entendido bien. ¿Me lo escribes?");
            audioCap = or(audioCap, "Hoy ya no puedo escuchar más audios. Escríbemelo y te contesto.");
            audioUnavailable = or(audioUnavailable, "Ahora mismo no puedo escuchar audios. ¿Me lo escribes? Te contesto al"
                    + " momento.");
            audioUnsubscribe = or(audioUnsubscribe, "Para darte de baja de los recordatorios, escribe BAJA.");
        }

        private static String or(String value, String fallback) {
            return value == null || value.isBlank() ? fallback : value;
        }
    }

    /**
     * maxNote: lo más que puede durar una nota para transcribirla (58 s: cabe con margen en una llamada de Chirp 3);
     * maxNoteDemo, en una demo (30 s). stageDeadline: el plazo de toda la etapa de voz, con la espera de turno, la
     * descarga y la transcripción (12 s). maxConcurrent: cuántos audios se atienden a la vez por instancia (4).
     * maxTranscriptChars: a cuánto se corta la transcripción antes de entrar en la atención (1.500).
     *
     * <p>Los topes de gasto (apartado 3.13, decididos por Pablo). monthlyBudgetEur: lo que un negocio puede gastar en
     * voz al mes (3 €, de los 10 € de su presupuesto); demoMonthlyBudgetEur, una demo (0,50 €). alertPercent: a qué
     * porcentaje de ese tope se avisa a Pablo (80). contactSecondsPerDay: el audio de un contacto en un día (600 s).
     * reservationSeconds: lo que se le reserva a un contacto antes de descargar una nota (60 s: ninguna dura más).
     * demoNotesPerDay: las notas de una demo en un día (10).
     */
    public record Limits(Duration maxNote, Duration maxNoteDemo, Duration stageDeadline, int maxConcurrent,
            int maxTranscriptChars, BigDecimal monthlyBudgetEur, BigDecimal demoMonthlyBudgetEur, int alertPercent,
            int contactSecondsPerDay, int reservationSeconds, int demoNotesPerDay) {

        public static final Limits DEFAULT = new Limits(Duration.ofSeconds(58), Duration.ofSeconds(30),
                Duration.ofSeconds(12), 4, 1_500);

        /** Con los topes de gasto por defecto. */
        public Limits(Duration maxNote, Duration maxNoteDemo, Duration stageDeadline, int maxConcurrent,
                int maxTranscriptChars) {
            this(maxNote, maxNoteDemo, stageDeadline, maxConcurrent, maxTranscriptChars, new BigDecimal("3"),
                    new BigDecimal("0.50"), 80, 600, 60, 10);
        }

        public Limits {
            if (maxNote == null || !maxNote.isPositive() || maxNote.compareTo(Duration.ofSeconds(60)) > 0
                    || maxNoteDemo == null || !maxNoteDemo.isPositive() || maxNoteDemo.compareTo(maxNote) > 0
                    || stageDeadline == null || !stageDeadline.isPositive() || maxConcurrent < 1 || maxTranscriptChars < 1) {
                throw new IllegalArgumentException("Límites de las notas de voz no válidos");
            }
            // La reserva tiene que cubrir la nota más larga: si no, el tope del contacto contaría de menos.
            if (monthlyBudgetEur == null || monthlyBudgetEur.signum() <= 0 || demoMonthlyBudgetEur == null
                    || demoMonthlyBudgetEur.signum() <= 0 || alertPercent < 1 || alertPercent > 100
                    || reservationSeconds < 60 || contactSecondsPerDay < reservationSeconds || demoNotesPerDay < 1) {
                throw new IllegalArgumentException("Topes de gasto de las notas de voz no válidos");
            }
        }
    }
}
