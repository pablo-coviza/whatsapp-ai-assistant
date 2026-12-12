package com.pablocoviza.assistant.driving.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

class WebhookSignatureVerifierTest {

    private static final byte[] BODY = "{\"object\":\"whatsapp_business_account\"}".getBytes(StandardCharsets.UTF_8);

    private final WebhookSignatureVerifier verifier = new WebhookSignatureVerifier("secreto");

    @Test
    void aceptaLaFirmaCorrecta() {
        assertThat(verifier.isValid(BODY, signature(BODY))).isTrue();
    }

    @Test
    void coincideConUnHmacCalculadoAparte() {
        // HMAC-SHA256("secreto", BODY) calculado con openssl:
        // printf '%s' '{"object":"whatsapp_business_account"}' | openssl dgst -sha256 -hmac secreto
        assertThat(HexFormat.of().formatHex(verifier.hmac(BODY)))
                .isEqualTo(OPENSSL_HMAC);
    }

    @Test
    void rechazaUnCuerpoModificado() {
        byte[] other = "{\"object\":\"otro\"}".getBytes(StandardCharsets.UTF_8);

        assertThat(verifier.isValid(other, signature(BODY))).isFalse();
    }

    @Test
    void rechazaCabecerasAusentesOMalFormadas() {
        assertThat(verifier.isValid(BODY, null)).isFalse();
        assertThat(verifier.isValid(BODY, "sha1=abc")).isFalse();
        assertThat(verifier.isValid(BODY, "sha256=no-es-hex")).isFalse();
        assertThat(verifier.isValid(BODY, "sha256=")).isFalse();
    }

    @Test
    void noArrancaSinSecreto() {
        assertThatThrownBy(() -> new WebhookSignatureVerifier(" ")).isInstanceOf(IllegalArgumentException.class);
    }

    private String signature(byte[] body) {
        return "sha256=" + HexFormat.of().formatHex(verifier.hmac(body));
    }

    private static final String OPENSSL_HMAC = "8c13592bdde0a606f919203219dfa5a8ec8b6b230c97a52c7094af797c19d63a";
}
