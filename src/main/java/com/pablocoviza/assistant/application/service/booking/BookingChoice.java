package com.pablocoviza.assistant.application.service.booking;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Los ids de las filas y los botones de la cita (docs/agenda-citas.md, 3.7): opacos, con versión y partes
 * separadas por «|». Vuelven en la pulsación del cliente y se tratan como datos suyos: parse solo comprueba
 * la forma; el caso de uso valida el resto con la ficha, la agenda y el reloj de ese momento. Las fechas y
 * horas son locales del negocio.
 */
sealed interface BookingChoice {

    String VERSION = "v1";
    Pattern SERVICE = Pattern.compile("[a-z][a-z0-9]{1,7}");
    Pattern PROFESSIONAL = SERVICE;
    Pattern APPOINTMENT = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    Pattern PROPOSAL = Pattern.compile("[A-Za-z0-9_-]{22}");
    DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT);
    DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HHmm").withResolverStyle(ResolverStyle.STRICT);
    String NONE = "-";

    String id();

    /** Menú: pedir cita. from: la primera fila de la página de servicios (0, la primera página). */
    record ShowServices(int from) implements BookingChoice {
        public ShowServices() {
            this(0);
        }

        public String id() {
            return from == 0 ? join("menu", "pedir") : join("menu", "pedir", Integer.toString(from));
        }
    }

    /** Menú: mis citas. */
    record ShowMine() implements BookingChoice {
        public String id() {
            return join("menu", "mis");
        }
    }

    /** «Allí estaré» en el recordatorio: el cliente confirma que viene a esa cita. */
    record Attend(String appointment) implements BookingChoice {
        public String id() {
            return join("asiste", appointment);
        }
    }

    /** La respuesta a «¿te lo recuerdo el día antes?»: sí o no, para todas sus citas con ese negocio. */
    record ReminderAnswer(boolean yes) implements BookingChoice {
        public String id() {
            return join("rec", yes ? "si" : "no");
        }
    }

    /**
     * Un servicio de la lista, con lo que el cliente pidió en su frase (día, franja y hora; «-» lo que no dijo):
     * al pulsarlo salen los huecos más cerca de lo pedido.
     */
    record Request(String service, BookingRequest.When when, String professional) implements BookingChoice {
        public Request(String service, BookingRequest.When when) {
            this(service, when, null);
        }

        public String id() {
            return with(professional, join("pide", service, when.date() == null ? NONE : DATE.format(when.date()),
                    when.part() == null ? NONE : when.part().wire(),
                    when.time() == null ? NONE : TIME.format(when.time()),
                    when.mode() == null ? NONE : when.mode().wire()));
        }
    }

    /** Días con hueco de un servicio, desde from. professional: el pedido por el cliente, o null (cualquiera). */
    record Days(String service, LocalDate from, String professional) implements BookingChoice {
        public Days(String service, LocalDate from) {
            this(service, from, null);
        }

        public String id() {
            return with(professional, join("dias", service, DATE.format(from)));
        }
    }

    /** Horas libres de un servicio un día, desde from (null: desde el principio). */
    record Hours(String service, LocalDate date, LocalTime from, String professional) implements BookingChoice {
        public Hours(String service, LocalDate date, LocalTime from) {
            this(service, date, from, null);
        }

        public String id() {
            return with(professional, from == null ? join("dia", service, DATE.format(date))
                    : join("horas", service, DATE.format(date), TIME.format(from)));
        }
    }

    /** La hora elegida: se propone si sigue libre. */
    record Hour(String service, LocalDateTime start, String professional) implements BookingChoice {
        public Hour(String service, LocalDateTime start) {
            this(service, start, null);
        }

        public String id() {
            return with(professional, join("hora", service, DATE.format(start.toLocalDate()) + "T"
                    + TIME.format(start.toLocalTime())));
        }
    }

    /** Días con hueco para mover una cita. */
    record ChangeDays(String appointment, LocalDate from) implements BookingChoice {
        public String id() {
            return join("cdias", appointment, DATE.format(from));
        }
    }

    record ChangeHours(String appointment, LocalDate date, LocalTime from) implements BookingChoice {
        public String id() {
            return from == null ? join("cdia", appointment, DATE.format(date))
                    : join("choras", appointment, DATE.format(date), TIME.format(from));
        }
    }

    record ChangeHour(String appointment, LocalDateTime start) implements BookingChoice {
        public String id() {
            return join("chora", appointment, DATE.format(start.toLocalDate()) + "T" + TIME.format(start.toLocalTime()));
        }
    }

    /** El único que tiene efecto: confirmar una propuesta guardada. */
    record Confirm(String proposal) implements BookingChoice {
        public String id() {
            return join("ok", proposal);
        }
    }

    record Discard(String proposal) implements BookingChoice {
        public String id() {
            return join("no", proposal);
        }
    }

    /** Una cita con sus botones de cambiar y cancelar. */
    record Detail(String appointment) implements BookingChoice {
        public String id() {
            return join("cita", appointment);
        }
    }

    record StartChange(String appointment) implements BookingChoice {
        public String id() {
            return join("camb", appointment);
        }
    }

    record StartCancel(String appointment) implements BookingChoice {
        public String id() {
            return join("canc", appointment);
        }
    }

    /** Vacío si el id no tiene la forma de ninguno: viene del cliente y puede ser cualquier cosa. */
    static Optional<BookingChoice> parse(String id) {
        if (id == null || id.length() > 200) {
            return Optional.empty();
        }
        String[] p = id.split("\\|", -1);
        if (p.length < 2 || !VERSION.equals(p[0])) {
            return Optional.empty();
        }
        try {
            BookingChoice choice = switch (p[1]) {
                case "menu" -> p.length == 3 && p[2].equals("pedir") ? new ShowServices()
                        : p.length == 4 && p[2].equals("pedir") ? new ShowServices(from(p[3]))
                        : p.length == 3 && p[2].equals("mis") ? new ShowMine() : null;
                case "pide" -> (p.length == 7 || p.length == 8) && SERVICE.matcher(p[2]).matches()
                        ? new Request(p[2], when(p), professional(p, 7)) : null;
                case "dias" -> (p.length == 4 || p.length == 5) && SERVICE.matcher(p[2]).matches()
                        ? new Days(p[2], date(p[3]), professional(p, 4)) : null;
                case "dia" -> (p.length == 4 || p.length == 5) && SERVICE.matcher(p[2]).matches()
                        ? new Hours(p[2], date(p[3]), null, professional(p, 4)) : null;
                case "horas" -> (p.length == 5 || p.length == 6) && SERVICE.matcher(p[2]).matches()
                        ? new Hours(p[2], date(p[3]), time(p[4]), professional(p, 5)) : null;
                case "hora" -> (p.length == 4 || p.length == 5) && SERVICE.matcher(p[2]).matches()
                        ? new Hour(p[2], dateTime(p[3]), professional(p, 4)) : null;
                case "cdias" -> p.length == 4 && APPOINTMENT.matcher(p[2]).matches()
                        ? new ChangeDays(p[2], date(p[3])) : null;
                case "cdia" -> p.length == 4 && APPOINTMENT.matcher(p[2]).matches()
                        ? new ChangeHours(p[2], date(p[3]), null) : null;
                case "choras" -> p.length == 5 && APPOINTMENT.matcher(p[2]).matches()
                        ? new ChangeHours(p[2], date(p[3]), time(p[4])) : null;
                case "chora" -> p.length == 4 && APPOINTMENT.matcher(p[2]).matches()
                        ? new ChangeHour(p[2], dateTime(p[3])) : null;
                case "ok" -> p.length == 3 && PROPOSAL.matcher(p[2]).matches() ? new Confirm(p[2]) : null;
                case "no" -> p.length == 3 && PROPOSAL.matcher(p[2]).matches() ? new Discard(p[2]) : null;
                case "cita" -> p.length == 3 && APPOINTMENT.matcher(p[2]).matches() ? new Detail(p[2]) : null;
                case "camb" -> p.length == 3 && APPOINTMENT.matcher(p[2]).matches() ? new StartChange(p[2]) : null;
                case "asiste" -> p.length == 3 && APPOINTMENT.matcher(p[2]).matches() ? new Attend(p[2]) : null;
                case "rec" -> p.length == 3 && (p[2].equals("si") || p[2].equals("no")) ? new ReminderAnswer(p[2].equals("si")) : null;
                case "canc" -> p.length == 3 && APPOINTMENT.matcher(p[2]).matches() ? new StartCancel(p[2]) : null;
                default -> null;
            };
            return Optional.ofNullable(choice);
        } catch (DateTimeParseException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** Lanza IllegalArgumentException si una parte no tiene la forma, o si la hora y su modo no van juntos. */
    private static BookingRequest.When when(String[] p) {
        return new BookingRequest.When(
                p[3].equals(NONE) ? null : date(p[3]),
                p[4].equals(NONE) ? null : BookingRequest.DayPart.fromWire(p[4]),
                p[5].equals(NONE) ? null : time(p[5]),
                p[6].equals(NONE) ? null : BookingRequest.TimeMode.fromWire(p[6]));
    }

    private static String join(String... parts) {
        return VERSION + "|" + String.join("|", parts);
    }

    /** El profesional pedido va al final solo si lo hay: los ids de siempre no cambian. */
    private static String with(String professional, String id) {
        return professional == null ? id : id + "|" + professional;
    }

    /** La parte at, si existe: el profesional pedido. Lanza si no tiene la forma. */
    private static String professional(String[] p, int at) {
        if (p.length <= at) {
            return null;
        }
        if (!PROFESSIONAL.matcher(p[at]).matches()) {
            throw new IllegalArgumentException("Profesional no válido");
        }
        return p[at];
    }

    private static int from(String text) {
        if (!text.matches("[1-9][0-9]?")) {
            throw new IllegalArgumentException("Página no válida");
        }
        return Integer.parseInt(text);
    }

    private static LocalDate date(String text) {
        return LocalDate.parse(text, DATE);
    }

    private static LocalTime time(String text) {
        return LocalTime.parse(text, TIME);
    }

    private static LocalDateTime dateTime(String text) {
        String[] parts = text.split("T", -1);
        if (parts.length != 2) {
            throw new DateTimeParseException("Fecha y hora sin T", text, 0);
        }
        return LocalDateTime.of(date(parts[0]), time(parts[1]));
    }
}
