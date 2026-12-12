package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.support.TestPrivacyKeys;
import org.junit.jupiter.api.Test;

class TextCipherTest {

    private final TextCipher cipher = new TextCipher(TestPrivacyKeys.key(7), 1);

    @Test
    void cifraYDescifraConLaVersionDelante() {
        String stored = cipher.encrypt("¿Cuánto cuesta un facial? 30 €");

        assertThat(stored).startsWith("v1:").doesNotContain("facial");
        assertThat(cipher.decrypt(stored)).contains("¿Cuánto cuesta un facial? 30 €");
    }

    @Test
    void elMismoTextoNoSeCifraIgualDosVeces() {
        assertThat(cipher.encrypt("hola")).isNotEqualTo(cipher.encrypt("hola"));
    }

    @Test
    void loQueNoSePuedeLeerSeIgnoraSinLanzar() {
        String stored = cipher.encrypt("hola");
        String tampered = stored.substring(0, stored.length() - 2) + (stored.endsWith("AA") ? "BB" : "AA");

        assertThat(cipher.decrypt(tampered)).isEmpty();
        assertThat(new TextCipher(TestPrivacyKeys.key(7), 2).decrypt(stored)).as("otra versión de clave").isEmpty();
        assertThat(new TextCipher(TestPrivacyKeys.key(8), 1).decrypt(stored)).as("otra clave").isEmpty();
        assertThat(cipher.decrypt("v1:")).isEmpty();
        assertThat(cipher.decrypt("v1:no-es-base64!!")).isEmpty();
        assertThat(cipher.decrypt(null)).isEmpty();
    }

    @Test
    void laClaveDerivadaDependeDeLaEtiqueta() {
        assertThat(TextCipher.hkdf(TestPrivacyKeys.key(7), "conversacion")).hasSize(32)
                .isEqualTo(TextCipher.hkdf(TestPrivacyKeys.key(7), "conversacion"))
                .isNotEqualTo(TextCipher.hkdf(TestPrivacyKeys.key(7), "otra"))
                .isNotEqualTo(TestPrivacyKeys.key(7));
    }
}
