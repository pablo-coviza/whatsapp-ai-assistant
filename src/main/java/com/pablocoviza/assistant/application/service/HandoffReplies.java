package com.pablocoviza.assistant.application.service;

import com.pablocoviza.assistant.application.service.booking.CalendarText;
import com.pablocoviza.assistant.application.settings.EnglishTexts;
import com.pablocoviza.assistant.application.settings.ReplySettings;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.HandoffReason;
import com.pablocoviza.assistant.domain.model.OpeningHours;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Lo que se le contesta a quien pasa al negocio: el texto fijo de su motivo (ReplySettings), con el nombre del
 * negocio y, si la ficha tiene horario, antes de qué hora le escribe una persona («Te escriben hoy antes de las
 * 14:00.»), calculado por el código con CalendarText (plan C4: «nunca promete “ahora” fuera del horario de la
 * ficha»). Sin horario, el texto va sin hora, como en T1. En inglés (EnglishTexts), lo mismo con la misma hora:
 * «They'll write to you today before 14:00.».
 */
public final class HandoffReplies {

    /** Si queda menos que esto para cerrar, no se promete «hoy antes de las»: se pasa al siguiente tramo. */
    static final Duration CLOSING_MARGIN = Duration.ofMinutes(30);

    private HandoffReplies() {
    }

    public static String reply(ReplySettings settings, Business business, HandoffReason reason, ZonedDateTime now) {
        String template = switch (reason) {
            case QUEJA -> settings.handoffReplyComplaint();
            case SALUD -> settings.handoffReplyHealth();
            case PERSONA, INSULTO -> settings.handoffReply();
        };
        return template.replace("{negocio}", business.name()).replace("{cuando}", when(business, now));
    }

    /** Lo mismo en inglés, para el cliente que escribe en inglés. */
    public static String replyEn(EnglishTexts texts, Business business, HandoffReason reason, ZonedDateTime now) {
        String when = business.openingHours()
                .flatMap(hours -> hours.next(now, CLOSING_MARGIN))
                .map(opening -> " " + sentenceEn(opening, now))
                .orElse("");
        return texts.handoff(reason).replace("{negocio}", business.name()).replace("{cuando}", when);
    }

    private static final DateTimeFormatter DAY_EN = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH);
    private static final DateTimeFormatter DAY_YEAR_EN = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH);

    private static String sentenceEn(OpeningHours.Opening opening, ZonedDateTime now) {
        if (opening.open()) {
            return "They'll write to you today before " + CalendarText.time(opening.end()) + ".";
        }
        LocalDate today = now.toLocalDate();
        String day = opening.date().equals(today)
                ? "today"
                : "on " + opening.date().format(opening.date().getYear() == today.getYear() ? DAY_EN : DAY_YEAR_EN);
        return "They'll write to you " + day + ", between " + CalendarText.time(opening.start()) + " and "
                + CalendarText.time(opening.end()) + ".";
    }

    /** « Te escriben hoy antes de las 14:00.», con su espacio delante, o vacío si la ficha no tiene horario. */
    static String when(Business business, ZonedDateTime now) {
        return business.openingHours()
                .flatMap(hours -> hours.next(now, CLOSING_MARGIN))
                .map(opening -> " " + sentence(opening, now))
                .orElse("");
    }

    private static String sentence(OpeningHours.Opening opening, ZonedDateTime now) {
        if (opening.open()) {
            return "Te escriben hoy antes de las " + CalendarText.time(opening.end()) + ".";
        }
        String day = opening.date().equals(now.toLocalDate())
                ? "hoy"
                : "el " + CalendarText.longDate(opening.date(), now.toLocalDate());
        return "Te escriben " + day + ", entre las " + CalendarText.time(opening.start()) + " y las "
                + CalendarText.time(opening.end()) + ".";
    }
}
