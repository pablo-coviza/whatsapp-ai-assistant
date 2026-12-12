package com.pablocoviza.assistant.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.domain.agenda.AgendaSettings;
import com.pablocoviza.assistant.domain.agenda.Professional;
import com.pablocoviza.assistant.infrastructure.config.AssistantProperties.AgendaConfig;
import com.pablocoviza.assistant.infrastructure.config.AssistantProperties.AgendaProfessionalConfig;
import com.pablocoviza.assistant.infrastructure.config.AssistantProperties.AgendaServiceConfig;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import com.pablocoviza.assistant.domain.agenda.ReminderSettings;
import com.pablocoviza.assistant.infrastructure.config.AssistantProperties.AgendaReminderConfig;

/** La agenda propia (own) en producción, los profesionales y la retención (docs/plan-recepcionista.md, T4). */
class AgendaSettingsFromConfigTest {

    private static final List<AgendaServiceConfig> SERVICES = List.of(
            new AgendaServiceConfig("s01", "Corte caballero", Duration.ofMinutes(30), new BigDecimal("15"), List.of()));

    @Test
    void laAgendaPropiaArrancaEnProduccionYLaDePruebasNo() {
        AgendaSettings own = AgendaSettingsFromConfig.settings("nora", agenda("own", "p01", null, null), "prd", false);

        assertThat(own.professionals()).containsExactly(new Professional("p01", null));
        assertThat(own.retention()).isEqualTo(Duration.ofDays(7));
        assertThatThrownBy(() -> AgendaSettingsFromConfig.settings("nora", agenda("test", "p01", null, null), "prd", false))
                .hasMessageContaining("no puede arrancar en producción").hasMessageContaining("own");
        assertThatThrownBy(() -> AgendaSettingsFromConfig.settings("nora", agenda("booksy", "p01", null, null), "prd", false))
                .hasMessageContaining("solo existen");
    }

    @Test
    void variosProfesionalesConNombreYSuRetencion() {
        AgendaSettings own = AgendaSettingsFromConfig.settings("nora", agenda("own", null,
                List.of(new AgendaProfessionalConfig("p01", "Marc"), new AgendaProfessionalConfig("p02", "Laura")),
                Duration.ofDays(30)), "prd", false);

        assertThat(own.professionals()).containsExactly(new Professional("p01", "Marc"), new Professional("p02", "Laura"));
        assertThat(own.professionalByTerm("laura")).contains(new Professional("p02", "Laura"));
        assertThat(own.withProfessional("p01")).isEqualTo(" con Marc");
        assertThat(own.retention()).isEqualTo(Duration.ofDays(30));
    }

    @Test
    void loQueNoCuadraNoArranca() {
        assertThatThrownBy(() -> AgendaSettingsFromConfig.settings("nora", agenda("own", "p01",
                List.of(new AgendaProfessionalConfig("p02", "Laura")), null), "prd", false))
                .hasMessageContaining("uno de los dos");
        assertThatThrownBy(() -> AgendaSettingsFromConfig.settings("nora", agenda("own", null, null, null), "prd", false))
                .hasMessageContaining("uno de los dos");
        assertThatThrownBy(() -> AgendaSettingsFromConfig.settings("nora", agenda("own", null,
                List.of(new AgendaProfessionalConfig("p01", "Marc"), new AgendaProfessionalConfig("p02", null)), null), "prd", false))
                .hasMessageContaining("necesita su nombre");
        assertThatThrownBy(() -> AgendaSettingsFromConfig.settings("nora", agenda("own", null,
                List.of(new AgendaProfessionalConfig("p01", "Marc"), new AgendaProfessionalConfig("p02", "marc")), null), "prd", false))
                .hasMessageContaining("se llaman igual");
        assertThatThrownBy(() -> AgendaSettingsFromConfig.settings("nora", agenda("own", "p01", null, Duration.ofHours(12)), "prd", false))
                .hasMessageContaining("de 1 a 90 días");
        assertThatThrownBy(() -> AgendaSettingsFromConfig.settings("nora", agenda("own", "p01", null, Duration.ofDays(91)), "prd", false))
                .hasMessageContaining("de 1 a 90 días");
    }

    private static AgendaConfig agenda(String type, String professional, List<AgendaProfessionalConfig> professionals,
            Duration retention) {
        return new AgendaConfig(type, "Calle Falsa, 1", professional, professionals, retention, SERVICES,
                Map.of("monday", List.of("10:00-14:00")), List.of(), Duration.ofMinutes(15), Duration.ZERO,
                Duration.ofHours(1), 14, 2, 3, Duration.ofMinutes(15), null);
    }

    @Test
    void losRecordatoriosLlevanSuPlantillaYSuIdioma() {
        assertThat(AgendaSettingsFromConfig.settings("nora", agenda("own", "p01", null, null), "prd", false).reminders()).isNull();
        assertThat(AgendaSettingsFromConfig.settings("nora", withReminders(new AgendaReminderConfig("recordatorio_cita_v1", null)),
                "prd", false).reminders()).isEqualTo(new ReminderSettings("recordatorio_cita_v1", "es_ES"));
        assertThatThrownBy(() -> AgendaSettingsFromConfig.settings("nora", withReminders(new AgendaReminderConfig("Recordatorio Cita", "es_ES")),
                "prd", false)).hasMessageContaining("plantilla");
    }

    private static AgendaConfig withReminders(AgendaReminderConfig reminders) {
        AgendaConfig c = agenda("own", "p01", null, null);
        return new AgendaConfig(c.type(), c.address(), c.professional(), c.professionals(), c.retention(), c.services(), c.hours(),
                c.closedDates(), c.step(), c.buffer(), c.minNotice(), c.horizonDays(), c.maxUpcomingPerContact(),
                c.maxActionsPerContactPerDay(), c.proposalTtl(), reminders);
    }
}
