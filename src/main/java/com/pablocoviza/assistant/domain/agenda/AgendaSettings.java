package com.pablocoviza.assistant.domain.agenda;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * La agenda de un negocio en su ficha: servicios, horario y reglas de reserva. Sin ella, el negocio no
 * reserva (manda su enlace, N0). Se valida al arrancar: una ficha que rompa una regla no arranca.
 *
 * <ul>
 *   <li>hours: tramos por día de la semana, ordenados y sin solaparse; un día sin tramos está cerrado.</li>
 *   <li>closedDates: días cerrados (festivos, vacaciones).</li>
 *   <li>step: cada cuánto empieza un hueco dentro de un tramo. buffer: margen tras cada servicio.</li>
 *   <li>minNotice: antelación mínima; proposalTtl: lo que vale una propuesta, nunca más que minNotice, así
 *       una propuesta confirmada en plazo nunca cae en el pasado.</li>
 *   <li>maxUpcoming: citas pendientes por contacto. maxActionsPerDay: reservas y cambios (cancelar no cuenta) por
 *       contacto y día.</li>
 *   <li>professionals: quién atiende (de 1 a 10). Con más de uno, un hueco está libre si lo está para alguno, y
 *       la cita se apunta al primero libre, o al que pidió el cliente por su nombre.</li>
 *   <li>retention: cuánto se guarda una cita después de acabar (de 1 a 90 días); lo decide el negocio con su
 *       contrato.</li>
 *   <li>reminders: los recordatorios del día antes (docs/recordatorios.md), con la plantilla aprobada en la cuenta
 *       de WhatsApp del negocio; null, sin recordatorios.</li>
 * </ul>
 */
public record AgendaSettings(
        String address,
        List<Professional> professionals,
        List<BookableService> services,
        Map<DayOfWeek, List<TimeRange>> hours,
        Set<LocalDate> closedDates,
        Duration step,
        Duration buffer,
        Duration minNotice,
        int horizonDays,
        int maxUpcoming,
        int maxActionsPerDay,
        Duration proposalTtl,
        Duration retention,
        ReminderSettings reminders) {

    /** Más de una página de la lista de WhatsApp (9 filas y «Más servicios»). */
    public static final int MAX_SERVICES = 30;
    public static final int MAX_PROFESSIONALS = 10;
    public static final Duration DEFAULT_RETENTION = Duration.ofDays(7);
    public static final Duration MAX_RETENTION = Duration.ofDays(90);

    public AgendaSettings {
        Objects.requireNonNull(address, "address");
        Objects.requireNonNull(professionals, "professionals");
        Objects.requireNonNull(services, "services");
        Objects.requireNonNull(retention, "retention");
        Objects.requireNonNull(hours, "hours");
        Objects.requireNonNull(closedDates, "closedDates");
        Objects.requireNonNull(step, "step");
        Objects.requireNonNull(buffer, "buffer");
        Objects.requireNonNull(minNotice, "minNotice");
        Objects.requireNonNull(proposalTtl, "proposalTtl");
        if (address.isBlank() || address.length() > 200) {
            throw new IllegalArgumentException("La dirección de la agenda es obligatoria (200 caracteres como mucho)");
        }
        if (professionals.isEmpty() || professionals.size() > MAX_PROFESSIONALS) {
            throw new IllegalArgumentException("La agenda necesita de 1 a " + MAX_PROFESSIONALS + " profesionales");
        }
        Set<String> professionalIds = new HashSet<>();
        Set<String> professionalTerms = new HashSet<>();
        for (Professional professional : professionals) {
            if (!professionalIds.add(professional.id())) {
                throw new IllegalArgumentException("Profesional repetido: " + professional.id());
            }
            if (professional.term().isPresent() && !professionalTerms.add(professional.term().get())) {
                throw new IllegalArgumentException("Dos profesionales se llaman igual: " + professional.name());
            }
        }
        if (professionals.size() > 1 && professionals.stream().anyMatch(p -> p.name() == null)) {
            throw new IllegalArgumentException("Con más de un profesional, cada uno necesita su nombre");
        }
        if (services.isEmpty() || services.size() > MAX_SERVICES) {
            throw new IllegalArgumentException("La agenda necesita de 1 a " + MAX_SERVICES + " servicios");
        }
        Set<String> ids = new HashSet<>();
        Set<String> names = new HashSet<>();
        Map<String, String> terms = new HashMap<>();
        for (BookableService service : services) {
            if (!ids.add(service.id()) || !names.add(service.name())) {
                throw new IllegalArgumentException("Servicio repetido: " + service.id());
            }
            // Una misma palabra no puede llevar a dos servicios: el intérprete no sabría cuál.
            for (String term : service.terms()) {
                String other = terms.putIfAbsent(term, service.id());
                if (other != null) {
                    throw new IllegalArgumentException("«" + term + "» nombra a la vez los servicios " + other + " y " + service.id());
                }
            }
        }
        Map<DayOfWeek, List<TimeRange>> sorted = new EnumMap<>(DayOfWeek.class);
        hours.forEach((day, ranges) -> {
            List<TimeRange> copy = new ArrayList<>(ranges);
            copy.sort(Comparator.comparing(TimeRange::start));
            for (int i = 1; i < copy.size(); i++) {
                if (copy.get(i).start().isBefore(copy.get(i - 1).end())) {
                    throw new IllegalArgumentException("Tramos de horario solapados el " + day);
                }
            }
            if (!copy.isEmpty()) {
                sorted.put(day, List.copyOf(copy));
            }
        });
        if (sorted.isEmpty()) {
            throw new IllegalArgumentException("La agenda no abre ningún día");
        }
        if (step.compareTo(Duration.ofMinutes(5)) < 0 || step.toSeconds() % 300 != 0) {
            throw new IllegalArgumentException("El paso entre huecos debe ser múltiplo de 5 min");
        }
        if (buffer.isNegative() || buffer.toSeconds() % 300 != 0) {
            throw new IllegalArgumentException("El margen debe ser múltiplo de 5 min");
        }
        if (minNotice.isNegative()) {
            throw new IllegalArgumentException("La antelación mínima no puede ser negativa");
        }
        if (horizonDays < 1 || horizonDays > 60) {
            throw new IllegalArgumentException("El horizonte debe ir de 1 a 60 días");
        }
        if (maxUpcoming < 1 || maxActionsPerDay < 1) {
            throw new IllegalArgumentException("Los topes de citas y acciones deben ser 1 o más");
        }
        if (proposalTtl.isNegative() || proposalTtl.isZero() || proposalTtl.compareTo(minNotice) > 0) {
            throw new IllegalArgumentException("La propuesta debe caducar antes que la antelación mínima");
        }
        if (retention.compareTo(Duration.ofDays(1)) < 0 || retention.compareTo(MAX_RETENTION) > 0) {
            throw new IllegalArgumentException("Las citas se guardan de 1 a 90 días después de acabar");
        }
        professionals = List.copyOf(professionals);
        services = List.copyOf(services);
        hours = Map.copyOf(sorted);
        closedDates = Set.copyOf(closedDates);
    }

    /** Sin recordatorios. */
    public AgendaSettings(String address, List<Professional> professionals, List<BookableService> services,
            Map<DayOfWeek, List<TimeRange>> hours, Set<LocalDate> closedDates, Duration step, Duration buffer,
            Duration minNotice, int horizonDays, int maxUpcoming, int maxActionsPerDay, Duration proposalTtl,
            Duration retention) {
        this(address, professionals, services, hours, closedDates, step, buffer, minNotice, horizonDays, maxUpcoming,
                maxActionsPerDay, proposalTtl, retention, null);
    }

    /** Un solo profesional sin nombre y la retención de siempre: la agenda de pruebas de staging y de la demo. */
    public AgendaSettings(String address, String professional, List<BookableService> services,
            Map<DayOfWeek, List<TimeRange>> hours, Set<LocalDate> closedDates, Duration step, Duration buffer,
            Duration minNotice, int horizonDays, int maxUpcoming, int maxActionsPerDay, Duration proposalTtl) {
        this(address, List.of(new Professional(professional, null)), services, hours, closedDates, step, buffer,
                minNotice, horizonDays, maxUpcoming, maxActionsPerDay, proposalTtl, DEFAULT_RETENTION, null);
    }

    /** La misma agenda con esos recordatorios (o sin ellos, con null). */
    public AgendaSettings withReminders(ReminderSettings reminders) {
        return new AgendaSettings(address, professionals, services, hours, closedDates, step, buffer, minNotice,
                horizonDays, maxUpcoming, maxActionsPerDay, proposalTtl, retention, reminders);
    }

    public Optional<BookableService> service(String id) {
        return services.stream().filter(s -> s.id().equals(id)).findFirst();
    }

    public Optional<Professional> professional(String id) {
        return professionals.stream().filter(p -> p.id().equals(id)).findFirst();
    }

    /** El profesional que nombra ese término normalizado («marc»), si hay más de uno y alguno se llama así. */
    public Optional<Professional> professionalByTerm(String term) {
        return professionals.stream().filter(p -> p.term().filter(term::equals).isPresent()).findFirst();
    }

    public List<String> professionalIds() {
        return professionals.stream().map(Professional::id).toList();
    }

    /** Cómo se le dice al cliente quién le atiende: « con Marc», o nada si solo hay uno. */
    public String withProfessional(String id) {
        if (professionals.size() < 2) {
            return "";
        }
        return professional(id).flatMap(Professional::displayName).map(n -> " con " + n).orElse("");
    }

    public List<TimeRange> hoursOn(DayOfWeek day) {
        return hours.getOrDefault(day, List.of());
    }

    /** Lo que ocupa en la agenda un servicio: su duración más el margen. */
    public Duration occupies(BookableService service) {
        return service.duration().plus(buffer);
    }
}
