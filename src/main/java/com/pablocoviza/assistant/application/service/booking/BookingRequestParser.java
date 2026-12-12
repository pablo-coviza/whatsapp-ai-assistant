package com.pablocoviza.assistant.application.service.booking;

import com.pablocoviza.assistant.application.service.booking.BookingRequest.DayPart;
import com.pablocoviza.assistant.application.service.booking.BookingRequest.Intent;
import com.pablocoviza.assistant.application.service.booking.BookingRequest.TimeMode;
import com.pablocoviza.assistant.application.service.booking.BookingRequest.When;
import com.pablocoviza.assistant.domain.agenda.BookableService;
import com.pablocoviza.assistant.domain.agenda.PlainText;
import com.pablocoviza.assistant.domain.agenda.Professional;
import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.TemporalAdjusters;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Entiende una frase de cita sin IA (docs/agenda-citas.md, 13): qué quiere (reservar, cambiar, cancelar), qué
 * servicio, qué día, qué franja y qué hora. Es puro: el día de hoy lo da quien llama (el del timestamp de Meta
 * en la zona del negocio). Ante la duda deja la parte vacía: lo peor que pasa es un menú de más o que conteste
 * la IA, nunca un efecto, porque el efecto solo llega con el botón de una propuesta.
 */
final class BookingRequestParser {

    private static final Set<String> BOOK_WORDS = Set.of("cita", "citas", "reservar", "reserva", "reservo", "reservame",
            "reservarme", "hueco", "huecos", "turno", "apuntame", "apuntarme", "disponibilidad");
    private static final List<String> BOOK_PHRASES = List.of("pedir hora", "coger hora", "hay hora", "teneis hora",
            "tienes hora", "hay sitio", "teneis sitio", "tienes sitio", "dar hora", "darme hora");
    /** Piden cita solo si además dicen cuándo: «¿puedo ir mañana a las 5?». */
    private static final List<String> VISIT_PHRASES = List.of("puedo ir", "puedo pasar", "puedo pasarme", "me paso",
            "pasarme", "me atiendes", "me atendeis", "me atiende", "atenderme", "me podeis atender", "me puedes atender",
            "podria ir", "podria pasar", "libre", "disponible");
    private static final Pattern CANCEL_VERB = Pattern.compile("\\b(cancel\\w*|anul\\w*)\\b");
    private static final Pattern CHANGE_VERB = Pattern.compile(
            "\\b(cambi\\w*|mover\\w*|muev\\w*|aplaz\\w*|adelanta\\w*|retrasa\\w*|modific\\w*)\\b");
    /** El verbo con la cita pegada: «cancélala», «cámbiamela», «muévela», «pásala al viernes». */
    private static final Pattern CANCEL_CLITIC = Pattern.compile("\\b(cancel|anul)(a|ar|ame)(la|lo|las|los)\\b");
    private static final Pattern CHANGE_CLITIC = Pattern.compile("\\b(cambi(a|ar|ame)|muev(e|eme)|mover|pas(a|ar|ame)"
            + "|aplaz(a|ar|ame)|adelant(a|ar|ame)|retras(a|ar|ame)|modific(a|ar|ame))(la|lo|las|los)\\b");
    private static final Pattern APPOINTMENT_NOUN = Pattern.compile("\\b(cita|citas|reserva|reservas|hora|turno)\\b");
    private static final Pattern MINE = Pattern.compile("\\b(mi|mis) (cita|citas|reserva|reservas)\\b");
    /** «Cancelar», «quiero cambiar»: tan corto que el verbo solo puede ir por la cita. */
    private static final int SHORT = 3;

    private static final Map<String, Integer> MONTHS = Map.ofEntries(Map.entry("enero", 1), Map.entry("febrero", 2),
            Map.entry("marzo", 3), Map.entry("abril", 4), Map.entry("mayo", 5), Map.entry("junio", 6),
            Map.entry("julio", 7), Map.entry("agosto", 8), Map.entry("septiembre", 9), Map.entry("setiembre", 9),
            Map.entry("octubre", 10), Map.entry("noviembre", 11), Map.entry("diciembre", 12));
    private static final String MONTH = "(enero|febrero|marzo|abril|mayo|junio|julio|agosto|septiembre|setiembre|octubre"
            + "|noviembre|diciembre)";
    private static final String WEEKDAY = "(lunes|martes|miercoles|jueves|viernes|sabado|domingo)";
    private static final List<String> WEEKDAYS = List.of("lunes", "martes", "miercoles", "jueves", "viernes", "sabado",
            "domingo");
    private static final Pattern NUMERIC_DATE = Pattern.compile("(?<![0-9/:.])(\\d{1,2})/(\\d{1,2})(?:/(\\d{4}|\\d{2}))?(?![0-9/])");
    private static final Pattern MONTH_DATE = Pattern.compile("\\b(\\d{1,2}) de " + MONTH + "\\b");
    private static final Pattern DAY_OF_MONTH = Pattern.compile("\\b(?:el|dia|" + WEEKDAY.substring(1, WEEKDAY.length() - 1)
            + ") (?:dia )?(\\d{1,2})\\b");
    private static final Pattern WEEKDAY_WORD = Pattern.compile("\\b" + WEEKDAY + "\\b");
    private static final Pattern NEXT_WEEK = Pattern.compile("\\b(semana que viene|proxima semana|semana proxima)\\b");

    private static final Pattern MORNING = Pattern.compile("\\b((por|a|en|de) la|esta) manana\\b|\\btemprano\\b|\\bprimera hora\\b");
    private static final Pattern AFTERNOON = Pattern.compile("\\b((por|a|en|de) la|esta) tarde\\b");
    private static final Pattern LATE = Pattern.compile("\\b((por|a|en|de) la|esta) noche\\b|\\bultima hora\\b|\\blo mas tarde\\b");

    private static final String HOUR_WORDS = "una|dos|tres|cuatro|cinco|seis|siete|ocho|nueve|diez|once|doce";
    private static final String MINUTE_WORDS = "media|cuarto|cinco|diez|veinte|veinticinco";
    /** La hora solo cuenta tras «a las», «sobre las», «a partir de las»…: así un precio no se lee como hora. */
    private static final Pattern TIME = Pattern.compile(
            "\\b(a eso de|a partir de|despues de|antes de|desde|hasta|entre|sobre|hacia|para|a) "
                    + "(?:las (\\d{1,2}(?![0-9])|(?:" + HOUR_WORDS + ")\\b)|la (una\\b|1(?![0-9])))"
                    + "(?:\\s*[:.h]\\s*(\\d{2})(?![0-9])|\\s+y\\s+(" + MINUTE_WORDS + "|\\d{1,2})\\b"
                    + "|\\s+menos\\s+(" + MINUTE_WORDS + "|\\d{1,2})\\b)?"
                    + "(?:\\s*h(?![a-z]))?"
                    + "(?:\\s+(?:de|por) la (manana|tarde|noche)\\b|\\s+(?:del|al) (mediodia)\\b)?");
    /** «17:30», «17h30», «17h», sin «a las». */
    private static final Pattern BARE_TIME = Pattern.compile("(?<![0-9:/.])(\\d{1,2})(?::(\\d{2})|h(\\d{2})?)(?![0-9a-z])");
    private static final Map<String, Integer> NUMBER_WORDS = Map.ofEntries(Map.entry("una", 1), Map.entry("dos", 2),
            Map.entry("tres", 3), Map.entry("cuatro", 4), Map.entry("cinco", 5), Map.entry("seis", 6),
            Map.entry("siete", 7), Map.entry("ocho", 8), Map.entry("nueve", 9), Map.entry("diez", 10),
            Map.entry("once", 11), Map.entry("doce", 12), Map.entry("media", 30), Map.entry("cuarto", 15),
            Map.entry("veinte", 20), Map.entry("veinticinco", 25));

    private BookingRequestParser() {
    }

    static BookingRequest parse(String text, List<BookableService> services, LocalDate today) {
        return parse(text, services, List.of(), today);
    }

    /** professionals: con más de uno, «con Marc» pide a ese; con uno solo no se busca a nadie. */
    static BookingRequest parse(String text, List<BookableService> services, List<Professional> professionals,
            LocalDate today) {
        String words = PlainText.normalize(text);
        if (words.isEmpty()) {
            return BookingRequest.NONE;
        }
        if (BookingIntent.isYes(words)) {
            return new BookingRequest(Intent.YES, null, false, When.ANY, null);
        }
        if (words.equals("baja")) {
            return new BookingRequest(Intent.OPT_OUT, null, false, When.ANY, null);
        }
        DayPart part = part(words);
        LocalDate date = date(words, prepared(text), today);
        SaidTime time = time(prepared(text), part);
        When when = new When(date, part, time == null ? null : time.time(), time == null ? null : time.mode());
        ServiceMatch service = service(words, services);
        Intent intent = intent(words, service, when);
        return intent == Intent.NONE ? BookingRequest.NONE
                : new BookingRequest(intent, service.id(), service.ambiguous(), when, professional(words, professionals));
    }

    /** «Con Marc»: el profesional que se llama así, si el negocio tiene más de uno. */
    private static String professional(String words, List<Professional> professionals) {
        if (professionals.size() < 2) {
            return null;
        }
        String padded = " " + words + " ";
        for (Professional professional : professionals) {
            if (professional.term().filter(t -> padded.contains(" con " + t + " ")).isPresent()) {
                return professional.id();
            }
        }
        return null;
    }

    private static Intent intent(String words, ServiceMatch service, When when) {
        boolean mine = MINE.matcher(words).find();
        boolean appointment = mine || APPOINTMENT_NOUN.matcher(words).find() || words.split(" ").length <= SHORT;
        if (CANCEL_CLITIC.matcher(words).find() || (CANCEL_VERB.matcher(words).find() && appointment)) {
            return Intent.CANCEL;
        }
        if (CHANGE_CLITIC.matcher(words).find() || (CHANGE_VERB.matcher(words).find() && appointment)) {
            return Intent.CHANGE;
        }
        if (mine) {
            return Intent.MANAGE;
        }
        String padded = " " + words + " ";
        for (String word : words.split(" ")) {
            if (BOOK_WORDS.contains(word)) {
                return Intent.BOOK;
            }
        }
        if (BOOK_PHRASES.stream().anyMatch(phrase -> padded.contains(" " + phrase + " "))) {
            return Intent.BOOK;
        }
        // «¿Me cortas el jueves a las 5?»: un servicio o «puedo ir» más cuándo. Un servicio solo («¿cuánto cuesta
        // un corte?») o un día solo («¿abrís el sábado?») son preguntas para la IA.
        boolean said = when.date() != null || when.part() != null || when.time() != null;
        boolean visit = VISIT_PHRASES.stream().anyMatch(phrase -> padded.contains(" " + phrase + " "));
        return said && (service.id() != null || service.ambiguous() || visit) ? Intent.BOOK : Intent.NONE;
    }

    // Servicio.

    private record ServiceMatch(String id, boolean ambiguous) {
    }

    private record Term(String text, String service) {
    }

    /** Gana la forma más larga («corte y barba» antes que «corte»); si nombra dos servicios, ninguno. */
    private static ServiceMatch service(String words, List<BookableService> services) {
        List<Term> terms = services.stream()
                .flatMap(s -> s.terms().stream().map(t -> new Term(t, s.id())))
                .sorted(Comparator.comparingInt((Term t) -> t.text().length()).reversed())
                .toList();
        String padded = " " + words + " ";
        boolean[] used = new boolean[padded.length()];
        Set<String> found = new LinkedHashSet<>();
        for (Term term : terms) {
            String needle = " " + term.text() + " ";
            for (int i = padded.indexOf(needle); i >= 0; i = padded.indexOf(needle, i + 1)) {
                int from = i + 1;
                int to = i + needle.length() - 1;
                if (unused(used, from, to)) {
                    for (int k = from; k < to; k++) {
                        used[k] = true;
                    }
                    found.add(term.service());
                }
            }
        }
        if (found.size() == 1) {
            return new ServiceMatch(found.iterator().next(), false);
        }
        return new ServiceMatch(null, found.size() > 1);
    }

    private static boolean unused(boolean[] used, int from, int to) {
        for (int k = from; k < to; k++) {
            if (used[k]) {
                return false;
            }
        }
        return true;
    }

    // Día.

    /**
     * Fecha explícita («el 23», «23 de octubre», «23/10»), relativa («hoy», «mañana», «pasado mañana») o día de la
     * semana («el jueves»: el siguiente; dicho en jueves, el de la semana que viene). Si algo no cuadra («mañana
     * jueves» un martes, «el martes o el miércoles», «el 31» en noviembre), ninguna: se le enseña lo primero libre.
     */
    private static LocalDate date(String words, String prepared, LocalDate today) {
        Set<LocalDate> explicit = explicit(words, prepared, today);
        Set<LocalDate> relative = relative(words, today);
        Set<DayOfWeek> weekdays = new HashSet<>();
        Matcher w = WEEKDAY_WORD.matcher(words);
        int firstWeekday = -1;
        while (w.find()) {
            weekdays.add(DayOfWeek.of(WEEKDAYS.indexOf(w.group(1)) + 1));
            firstWeekday = firstWeekday < 0 ? w.start() : firstWeekday;
        }
        if (explicit.contains(null) || explicit.size() > 1 || relative.size() > 1 || weekdays.size() > 1) {
            return null;
        }
        if (!explicit.isEmpty() && !relative.isEmpty() && !explicit.equals(relative)) {
            return null;
        }
        LocalDate date = !explicit.isEmpty() ? explicit.iterator().next()
                : !relative.isEmpty() ? relative.iterator().next() : null;
        if (weekdays.isEmpty()) {
            return date;
        }
        DayOfWeek weekday = weekdays.iterator().next();
        if (date != null) {
            return date.getDayOfWeek() == weekday ? date : null;
        }
        return byWeekday(words, firstWeekday, weekday, today);
    }

    /** Las fechas con número; null dentro si alguna no existe. «23/10» y «23 de octubre» mandan sobre «el 23». */
    private static Set<LocalDate> explicit(String words, String prepared, LocalDate today) {
        Set<LocalDate> dates = new HashSet<>();
        Matcher numeric = NUMERIC_DATE.matcher(prepared);
        while (numeric.find()) {
            int day = Integer.parseInt(numeric.group(1));
            int month = Integer.parseInt(numeric.group(2));
            dates.add(numeric.group(3) == null ? nextWithMonth(today, day, month)
                    : withYear(today, day, month, year(numeric.group(3))));
        }
        Matcher named = MONTH_DATE.matcher(words);
        while (named.find()) {
            dates.add(nextWithMonth(today, Integer.parseInt(named.group(1)), MONTHS.get(named.group(2))));
        }
        if (dates.isEmpty()) {
            Matcher dayOnly = DAY_OF_MONTH.matcher(words);
            while (dayOnly.find()) {
                dates.add(nextDayOfMonth(today, Integer.parseInt(dayOnly.group(1))));
            }
        }
        return dates;
    }

    private static Set<LocalDate> relative(String words, LocalDate today) {
        Set<LocalDate> dates = new HashSet<>();
        String[] tokens = words.split(" ");
        for (int i = 0; i < tokens.length; i++) {
            String previous = i == 0 ? "" : tokens[i - 1];
            if (tokens[i].equals("hoy")) {
                dates.add(today);
            } else if (previous.equals("esta") && Set.of("manana", "tarde", "noche").contains(tokens[i])) {
                // «Esta mañana», «esta tarde»: hoy.
                dates.add(today);
            } else if (tokens[i].equals("manana") && previous.equals("pasado")) {
                dates.add(today.plusDays(2));
            } else if (tokens[i].equals("manana") && !Set.of("la", "esta").contains(previous)) {
                // «Por la mañana» es una franja, no el día de mañana.
                dates.add(today.plusDays(1));
            }
        }
        return dates;
    }

    private static LocalDate byWeekday(String words, int start, DayOfWeek weekday, LocalDate today) {
        if (NEXT_WEEK.matcher(words).find()) {
            return today.with(TemporalAdjusters.next(DayOfWeek.MONDAY)).plusDays(weekday.getValue() - 1L);
        }
        if (words.substring(0, start).strip().endsWith("este") && weekday == today.getDayOfWeek()) {
            return today;
        }
        return today.with(TemporalAdjusters.next(weekday));
    }

    /** «El 23»: este mes si aún no ha pasado, si no el que viene; null si ese mes no tiene ese día. */
    private static LocalDate nextDayOfMonth(LocalDate today, int day) {
        LocalDate month = day >= today.getDayOfMonth() ? today : today.plusMonths(1);
        return valid(month.getYear(), month.getMonthValue(), day);
    }

    /** «23 de octubre», «23/10»: este año si aún no ha pasado, si no el que viene. */
    private static LocalDate nextWithMonth(LocalDate today, int day, int month) {
        LocalDate date = valid(today.getYear(), month, day);
        if (date != null && date.isBefore(today)) {
            date = valid(today.getYear() + 1, month, day);
        }
        return date;
    }

    private static LocalDate withYear(LocalDate today, int day, int month, int year) {
        LocalDate date = valid(year, month, day);
        return date == null || date.isBefore(today) ? null : date;
    }

    private static int year(String text) {
        int year = Integer.parseInt(text);
        return text.length() == 2 ? 2000 + year : year;
    }

    private static LocalDate valid(int year, int month, int day) {
        try {
            return LocalDate.of(year, month, day);
        } catch (DateTimeException e) {
            return null;
        }
    }

    // Franja y hora.

    private static DayPart part(String words) {
        boolean morning = MORNING.matcher(words).find();
        boolean afternoon = AFTERNOON.matcher(words).find();
        boolean late = LATE.matcher(words).find();
        if (morning && (afternoon || late)) {
            return null;
        }
        return morning ? DayPart.MORNING : late ? DayPart.LATE : afternoon ? DayPart.AFTERNOON : null;
    }

    private record SaidTime(LocalTime time, TimeMode mode) {
    }

    private static SaidTime time(String prepared, DayPart part) {
        Matcher m = TIME.matcher(prepared);
        if (m.find()) {
            String hourText = m.group(2) != null ? m.group(2) : m.group(3);
            int hour = number(hourText);
            String qualifier = m.group(7) != null ? m.group(7) : m.group(8);
            int h24 = hour24(hour, qualifier, part);
            if (h24 < 0) {
                return null;
            }
            LocalTime time;
            if (m.group(4) != null) {
                time = minutes(h24, Integer.parseInt(m.group(4)));
            } else if (m.group(5) != null) {
                time = minutes(h24, number(m.group(5)));
            } else if (m.group(6) != null) {
                int before = number(m.group(6));
                time = before < 1 || before > 59 ? null : LocalTime.of(h24, 0).minusMinutes(before);
            } else {
                time = LocalTime.of(h24, 0);
            }
            return time == null ? null : new SaidTime(time, mode(m.group(1)));
        }
        Matcher bare = BARE_TIME.matcher(prepared);
        if (bare.find()) {
            int h24 = hour24(Integer.parseInt(bare.group(1)), null, part);
            String minutes = bare.group(2) != null ? bare.group(2) : bare.group(3);
            LocalTime time = h24 < 0 ? null : minutes(h24, minutes == null ? 0 : Integer.parseInt(minutes));
            return time == null ? null : new SaidTime(time, TimeMode.AT);
        }
        return null;
    }

    private static TimeMode mode(String lead) {
        return switch (lead) {
            case "a partir de", "despues de", "desde", "entre" -> TimeMode.FROM;
            case "antes de", "hasta" -> TimeMode.UNTIL;
            default -> TimeMode.AT;
        };
    }

    /**
     * De 1 a 8 sin más es por la tarde («a las 5»: 17:00); de 9 a 12, por la mañana. «De la mañana», «de la
     * tarde» o la franja de la frase mandan sobre esa regla. -1 si no es una hora.
     */
    private static int hour24(int hour, String qualifier, DayPart part) {
        if (hour > 23) {
            return -1;
        }
        if (hour == 0 || hour >= 13) {
            return hour;
        }
        if (qualifier != null) {
            return qualifier.equals("manana") || hour == 12 ? hour : hour + 12;
        }
        if (part != null) {
            return part == DayPart.MORNING || hour == 12 ? hour : hour + 12;
        }
        return hour <= 8 ? hour + 12 : hour;
    }

    private static LocalTime minutes(int hour, int minutes) {
        return minutes > 59 ? null : LocalTime.of(hour, minutes);
    }

    private static int number(String text) {
        Integer word = NUMBER_WORDS.get(text);
        return word != null ? word : Integer.parseInt(text);
    }

    /** Como PlainText, pero deja «:», «/» y «.» para leer «17:30» y «23/10». */
    private static String prepared(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        String plain = Normalizer.normalize(lower, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return plain.replaceAll("[^a-z0-9:/.]+", " ").strip();
    }
}
