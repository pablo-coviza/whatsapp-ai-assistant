package com.pablocoviza.assistant.infrastructure.config;

import com.pablocoviza.assistant.domain.agenda.AgendaSettings;
import com.pablocoviza.assistant.domain.agenda.BookableService;
import com.pablocoviza.assistant.domain.agenda.Professional;
import com.pablocoviza.assistant.domain.agenda.ReminderSettings;
import com.pablocoviza.assistant.domain.agenda.TimeRange;
import java.time.DayOfWeek;
import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * La agenda de la ficha de un negocio, validada al arrancar: si algo no cuadra, la app no arranca y el
 * mensaje dice qué negocio y qué regla. Dos tipos, con el mismo código detrás (la agenda en Firestore): test es
 * la agenda de pruebas, que no arranca en producción salvo en un negocio de demostración (demo: true, inventado);
 * own es la agenda propia del negocio en el asistente (docs/plan-recepcionista.md, T4), que sí arranca en
 * producción, con la retención de citas que diga su ficha.
 */
final class AgendaSettingsFromConfig {

    /** La agenda de pruebas en Firestore (docs/agenda-citas.md): staging y la demo. */
    static final String TEST_AGENDA = "test";
    /** La agenda propia del negocio, en producción. */
    static final String OWN_AGENDA = "own";

    private AgendaSettingsFromConfig() {
    }

    static AgendaSettings settings(String businessId, AssistantProperties.AgendaConfig config, String environment,
            boolean demo) {
        if (!TEST_AGENDA.equals(config.type()) && !OWN_AGENDA.equals(config.type())) {
            throw new IllegalStateException("La agenda del negocio " + businessId + " es de tipo " + config.type()
                    + ": solo existen la de pruebas (test) y la propia (own)");
        }
        if (TEST_AGENDA.equals(config.type()) && "prd".equals(environment) && !demo) {
            throw new IllegalStateException("El negocio " + businessId + " tiene la agenda de pruebas, que no puede"
                    + " arrancar en producción salvo en un negocio de demostración; la suya es de tipo own");
        }
        try {
            return new AgendaSettings(
                    config.address(),
                    professionals(config),
                    config.services().stream()
                            .map(s -> new BookableService(s.id(), s.name(), s.duration(), s.priceEur(),
                                    s.aliases() == null ? List.of() : s.aliases()))
                            .toList(),
                    hours(config.hours()),
                    config.closedDates() == null ? Set.of() : Set.copyOf(config.closedDates()),
                    config.step(),
                    config.buffer() == null ? Duration.ZERO : config.buffer(),
                    config.minNotice(),
                    config.horizonDays(),
                    config.maxUpcomingPerContact(),
                    config.maxActionsPerContactPerDay(),
                    config.proposalTtl(),
                    config.retention() == null ? AgendaSettings.DEFAULT_RETENTION : config.retention(),
                    config.reminders() == null ? null
                            : new ReminderSettings(config.reminders().template(), config.reminders().language()));
        } catch (RuntimeException e) {
            throw new IllegalStateException("La agenda del negocio " + businessId + " no es válida: " + e.getMessage(), e);
        }
    }

    /** professional (uno) o professionals (varios con nombre): uno de los dos, no los dos ni ninguno. */
    private static List<Professional> professionals(AssistantProperties.AgendaConfig config) {
        boolean one = config.professional() != null && !config.professional().isBlank();
        boolean several = config.professionals() != null && !config.professionals().isEmpty();
        if (one == several) {
            throw new IllegalArgumentException("la agenda lleva professional (uno) o professionals (varios), uno de los dos");
        }
        if (one) {
            return List.of(new Professional(config.professional(), null));
        }
        return config.professionals().stream().map(p -> new Professional(p.id(), p.name())).toList();
    }

    /** Horario por día de la semana en inglés («monday») con tramos «10:00-14:00», como lo escribe la ficha. */
    static Map<DayOfWeek, List<TimeRange>> hours(Map<String, List<String>> config) {
        Map<DayOfWeek, List<TimeRange>> hours = new EnumMap<>(DayOfWeek.class);
        config.forEach((day, ranges) -> hours.put(DayOfWeek.valueOf(day.toUpperCase(Locale.ROOT)),
                ranges.stream().map(TimeRange::parse).toList()));
        return hours;
    }
}
