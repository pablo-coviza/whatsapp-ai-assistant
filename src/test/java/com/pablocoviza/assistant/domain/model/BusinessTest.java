package com.pablocoviza.assistant.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class BusinessTest {

    private static Business withSilence(Duration silence) {
        return new Business(new BusinessId("estudio-nora"), "Estudio Nora", "1", "i", "f", null, silence);
    }

    @Test
    void sinValorElSilencioTrasLaRespuestaDelNegocioEsDe12Horas() {
        assertThat(withSilence(null).silenceAfterBusinessReply()).isEqualTo(Duration.ofHours(12));
        assertThat(new Business(new BusinessId("estudio-nora"), "Estudio Nora", "1", "i", "f").silenceAfterBusinessReply())
                .isEqualTo(Duration.ofHours(12));
    }

    @Test
    void admiteDeCeroASieteDias() {
        assertThat(withSilence(Duration.ZERO).silenceAfterBusinessReply()).isZero();
        assertThat(withSilence(Duration.ofDays(7)).silenceAfterBusinessReply()).isEqualTo(Duration.ofDays(7));
    }

    @Test
    void rechazaUnSilencioNegativoOMasLargoQueElTope() {
        assertThatThrownBy(() -> withSilence(Duration.ofHours(-1))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("estudio-nora");
        assertThatThrownBy(() -> withSilence(Duration.ofDays(7).plusSeconds(1))).isInstanceOf(IllegalArgumentException.class);
    }
}
