package com.pablocoviza.assistant.application.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** La dirección pública del panel, la que va en los correos al negocio (20/11/2026). */
class PanelSettingsTest {

    @Test
    void laDireccionPublicaSeEscribeEnLosAvisosSinElEsquema() {
        PanelSettings settings = new PanelSettings(null, " https://pablocoviza.com/panel ");

        assertThat(settings.publicUrl()).isEqualTo("https://pablocoviza.com/panel");
        assertThat(settings.publicAddress()).isEqualTo("pablocoviza.com/panel");
        assertThat(new PanelSettings(null, "https://wa.pablocoviza.com").publicAddress()).isEqualTo("wa.pablocoviza.com");
    }

    @Test
    void sinDireccionPublicaNoHayNadaQueEscribir() {
        assertThat(new PanelSettings("panel.example.com").publicUrl()).isNull();
        assertThat(new PanelSettings(null, "  ").publicAddress()).isNull();
    }

    /** Detrás va «#token»: una dirección con «#», «?», barra final, puerto o sin https rompería el enlace o lo abriría. */
    @Test
    void laDireccionPublicaEsHttpsUnDominioYUnaRutaSencilla() {
        for (String bad : new String[] {"http://pablocoviza.com/panel", "pablocoviza.com/panel", "https://pablocoviza.com/panel/",
                "https://pablocoviza.com/panel#x", "https://pablocoviza.com/panel?a=1", "https://pablocoviza.com:8443/panel",
                "https://localhost/panel", "https://Pablocoviza.com/panel", "https://pablocoviza.com/pa nel",
                "https://usuario@pablocoviza.com/panel"}) {
            assertThatThrownBy(() -> new PanelSettings(null, bad)).as(bad).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("dirección pública del panel");
        }
    }
}
