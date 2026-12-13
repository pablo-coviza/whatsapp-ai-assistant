package com.pablocoviza.assistant.driven.speech;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Los idiomas de una llamada a Chirp 3: uno o dos. Con tres no se transcribió ninguna nota en producción (12/12/2026). */
class ChirpSettingsTest {

    @Test
    void admiteUnoODosIdiomasEnSuOrden() {
        assertThat(settings("es-ES").languages()).containsExactly("es-ES");
        assertThat(settings("es-ES", "en-US").languages()).isEqualTo(ChirpSettings.DEFAULT_LANGUAGES);
        assertThat(settings("ca-ES", "es-ES").languages()).as("el valenciano delante para quien escribe en valenciano")
                .isEqualTo(ChirpSettings.VALENCIAN_LANGUAGES);
    }

    @Test
    void conTresIdiomasNoArranca() {
        assertThatIllegalArgumentException().isThrownBy(() -> settings("es-ES", "ca-ES", "en-US"));
    }

    private static ChirpSettings settings(String... languages) {
        return new ChirpSettings(ChirpSettings.DEFAULT_BASE_URL, "acme-prueba", List.of(languages), Duration.ofSeconds(8));
    }
}
