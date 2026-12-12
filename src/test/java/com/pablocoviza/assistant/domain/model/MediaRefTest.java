package com.pablocoviza.assistant.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** El id del medio acaba en una dirección de Meta: solo cifras, y nunca en un log. */
class MediaRefTest {

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "abc", "../v25.0/me", "123/456", "123?x=1", "１２３", "-1", "12 34",
            "11111111111111111111111111111111111111111"})
    void unIdQueNoSonCifrasNoVale(String id) {
        assertThat(MediaRef.validId(id)).isFalse();
        assertThatThrownBy(() -> new MediaRef(id, "audio/ogg", true)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sinIdNoHayReferencia() {
        assertThat(MediaRef.validId(null)).isFalse();
        assertThatThrownBy(() -> new MediaRef(null, "audio/ogg", true)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void elFormatoVaEnMinusculasYVacioSiNoVieneOEsDemasiadoLargo() {
        assertThat(new MediaRef("1000000000000987", " Audio/OGG; codecs=opus ", true).mimeType()).isEqualTo("audio/ogg; codecs=opus");
        assertThat(new MediaRef("1000000000000987", null, false).mimeType()).isEmpty();
        assertThat(new MediaRef("1000000000000987", "a".repeat(101), false).mimeType()).isEmpty();
    }

    @Test
    void noImprimeElIdNiElFormato() {
        assertThat(new MediaRef("1000000000000987", "audio/ogg; codecs=opus", true).toString())
                .doesNotContain("1000000000000987", "ogg").contains("voice=true");
    }
}
