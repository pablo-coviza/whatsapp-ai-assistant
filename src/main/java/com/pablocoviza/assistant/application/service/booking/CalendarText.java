package com.pablocoviza.assistant.application.service.booking;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Locale;

/**
 * Fechas, horas, precios y duraciones en español, siempre calculados por el código (plan, 3.7): el modelo
 * nunca pone un día de la semana. Fechas absolutas, nunca «hoy» ni «mañana», porque una lista se puede
 * pulsar al día siguiente.
 */
public final class CalendarText {

    private static final String[] DAYS = {"lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo"};
    private static final String[] SHORT_DAYS = {"lun", "mar", "mié", "jue", "vie", "sáb", "dom"};
    private static final String[] MONTHS = {"enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto",
        "septiembre", "octubre", "noviembre", "diciembre"};
    private static final String[] SHORT_MONTHS = {"ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sept", "oct",
        "nov", "dic"};
    /** El título de una fila de lista de WhatsApp. */
    private static final int ROW_TITLE = 24;

    private CalendarText() {
    }

    /** «jueves 22 de octubre»; con el año solo si no es el de today («lunes 4 de enero de 2027»). */
    public static String longDate(LocalDate date, LocalDate today) {
        return date.getYear() == today.getYear() ? dayMonth(date) : dayMonth(date) + " de " + date.getYear();
    }

    /** «jueves 22 de octubre». */
    public static String dayMonth(LocalDate date) {
        return day(date.getDayOfWeek()) + " " + date.getDayOfMonth() + " de " + MONTHS[date.getMonthValue() - 1];
    }

    /** Título de fila: «Jueves 22 de octubre», o con el mes abreviado si no cabe en 24 («Miércoles 30 de sept.»). */
    public static String dayTitle(LocalDate date) {
        String full = capitalize(dayMonth(date));
        if (full.length() <= ROW_TITLE) {
            return full;
        }
        return capitalize(day(date.getDayOfWeek()) + " " + date.getDayOfMonth() + " de "
                + SHORT_MONTHS[date.getMonthValue() - 1] + ".");
    }

    /** «Jue 22 oct». */
    public static String shortDate(LocalDate date) {
        return capitalize(SHORT_DAYS[date.getDayOfWeek().getValue() - 1]) + " " + date.getDayOfMonth() + " "
                + SHORT_MONTHS[date.getMonthValue() - 1];
    }

    /** «Jue 22»: para el título de un botón, que admite 20 caracteres («Jue 22, 17:30»). */
    public static String dayShort(LocalDate date) {
        return capitalize(SHORT_DAYS[date.getDayOfWeek().getValue() - 1]) + " " + date.getDayOfMonth();
    }

    /** «10:30». */
    public static String time(LocalTime time) {
        return "%02d:%02d".formatted(time.getHour(), time.getMinute());
    }

    /** «15 €», «12,50 €». */
    public static String price(BigDecimal eur) {
        BigDecimal value = eur.stripTrailingZeros();
        if (value.scale() <= 0) {
            return value.toBigInteger() + " €";
        }
        return String.format(Locale.ROOT, "%.2f", value).replace('.', ',') + " €";
    }

    /** «30 min», «1 h», «1 h 15 min». */
    public static String duration(Duration duration) {
        long hours = duration.toHours();
        long minutes = duration.toMinutesPart();
        if (hours == 0) {
            return minutes + " min";
        }
        return minutes == 0 ? hours + " h" : hours + " h " + minutes + " min";
    }

    public static String capitalize(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    private static String day(DayOfWeek day) {
        return DAYS[day.getValue() - 1];
    }
}
