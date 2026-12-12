package com.pablocoviza.assistant.driving.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import tools.jackson.core.exc.StreamConstraintsException;

class WebhookPayloadReaderTest {

    private final WebhookPayloadReader reader = new WebhookPayloadReader();

    @Test
    void leeUnWebhookNormalDeMeta() {
        byte[] body = """
                {"object": "whatsapp_business_account", "entry": [{"id": "1", "changes": [{"field": "messages",
                 "value": {"metadata": {"phone_number_id": "1234567890"},
                  "messages": [{"from": "34600000001", "id": "wamid.1", "timestamp": "1792058400",
                   "type": "text", "text": {"body": "Hola"}}]}}]}]}
                """.getBytes(StandardCharsets.UTF_8);

        assertThat(reader.read(body).entry().getFirst().changes().getFirst().value().messages().getFirst().id())
                .isEqualTo("wamid.1");
    }

    @Test
    void rechazaUnAnidamientoExcesivoAunqueVayaEnUnCampoQueNoSeUsa() {
        int depth = WebhookPayloadReader.MAX_NESTING_DEPTH + 1;
        byte[] body = ("{\"x\":" + "[".repeat(depth) + "]".repeat(depth) + "}").getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> reader.read(body)).isInstanceOf(StreamConstraintsException.class);
    }

    @Test
    void rechazaUnTextoDemasiadoLargo() {
        byte[] body = ("{\"object\":\"" + "a".repeat(WebhookPayloadReader.MAX_STRING_LENGTH + 1) + "\"}")
                .getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> reader.read(body)).isInstanceOf(StreamConstraintsException.class);
    }
}
