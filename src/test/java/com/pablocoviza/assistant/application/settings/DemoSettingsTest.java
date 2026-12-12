package com.pablocoviza.assistant.application.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.domain.model.BusinessId;
import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * El gasto de las demos por contacto y la caducidad de sus perfiles (docs/demo-por-contacto.md, decidido por Pablo el
 * 5/11/2026), y qué negocios son del número de la demo.
 */
class DemoSettingsTest {

    private static final BusinessId BASE = new BusinessId("barberia-norte");

    private static DemoSettings settings(BusinessId base, String budget, String total, Duration profileTtl) {
        return new DemoSettings(base, Duration.ofDays(7), "Saludo", "Saludo con cita", null, null, null, null,
                budget == null ? null : new BigDecimal(budget), total == null ? null : new BigDecimal(total), profileTtl);
    }

    @Test
    void sinDecirloSonLosDeApplicationYml() {
        DemoSettings settings = new DemoSettings(BASE, Duration.ofDays(7), "Saludo");

        assertThat(settings.monthlyBudgetEur()).isEqualByComparingTo("2");
        assertThat(settings.totalMonthlyBudgetEur()).isEqualByComparingTo("20");
        assertThat(settings.profileTtl()).isEqualTo(Duration.ofDays(30));
    }

    @Test
    void elPresupuestoDeCadaDemoEsPositivo() {
        for (String budget : new String[] {"0", "-0.01"}) {
            assertThatThrownBy(() -> settings(BASE, budget, "20", Duration.ofDays(30))).as(budget)
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("monthly-budget-eur");
        }
    }

    @Test
    void elDeTodasJuntasNoEsMenorQueElDeUna() {
        assertThatThrownBy(() -> settings(BASE, "2", "1.99", Duration.ofDays(30)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("total-monthly-budget-eur");
        assertThat(settings(BASE, "2", "2", Duration.ofDays(30)).totalMonthlyBudgetEur()).isEqualByComparingTo("2");
    }

    @Test
    void laCaducidadDeLosPerfilesEsPositiva() {
        for (Duration ttl : new Duration[] {Duration.ZERO, Duration.ofDays(-1)}) {
            assertThatThrownBy(() -> settings(BASE, "2", "20", ttl)).as(ttl.toString())
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("profile-ttl");
        }
        assertThat(settings(BASE, "2", "20", Duration.ofDays(90)).profileTtl()).as("sin tope: son datos del negocio")
                .isEqualTo(Duration.ofDays(90));
    }

    /** Solo el saludo de una demo con agenda puede invitar a pedir una cita; los dos textos tienen que estar. */
    @Test
    void elSaludoConCitaEsSoloParaLasDemosConAgenda() {
        DemoSettings settings = settings(BASE, "2", "20", Duration.ofDays(30));

        assertThat(settings.greeting(false)).isEqualTo("Saludo");
        assertThat(settings.greeting(true)).isEqualTo("Saludo con cita");
        assertThat(new DemoSettings(BASE, Duration.ofDays(7), "Saludo").greeting(true)).as("sin decirlo, el mismo")
                .isEqualTo("Saludo");
        for (String blank : new String[] {"", "  "}) {
            assertThatThrownBy(() -> new DemoSettings(BASE, Duration.ofDays(7), "Saludo", blank)).as("«" + blank + "»")
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("greeting-with-agenda");
        }
        assertThatThrownBy(() -> new DemoSettings(BASE, Duration.ofDays(7), "Saludo", null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void sinValoresNoArranca() {
        assertThatThrownBy(() -> settings(BASE, null, "20", Duration.ofDays(30))).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> settings(BASE, "2", null, Duration.ofDays(30))).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> settings(BASE, "2", "20", null)).isInstanceOf(NullPointerException.class);
    }

    /** Del número de la demo son el negocio base y sus «demo-…»; con la demo apagada, ninguno. */
    @Test
    void delNumeroDeLaDemoSonElBaseYSusDemos() {
        DemoSettings on = new DemoSettings(BASE, Duration.ofDays(7), "Saludo");
        DemoSettings off = new DemoSettings(null, Duration.ofDays(7), "Saludo");
        BusinessId demo = new BusinessId("demo-peluqueria-lola-k7q3x9");
        BusinessId other = new BusinessId("estudio-nora");

        assertThat(on.isDemo(demo)).isTrue();
        assertThat(on.isDemo(BASE)).isFalse();
        assertThat(on.isDemo(other)).isFalse();
        assertThat(on.onDemoNumber(demo)).isTrue();
        assertThat(on.onDemoNumber(BASE)).isTrue();
        assertThat(on.onDemoNumber(other)).isFalse();
        assertThat(off.isDemo(demo)).isFalse();
        assertThat(off.onDemoNumber(demo)).isFalse();
    }
}
