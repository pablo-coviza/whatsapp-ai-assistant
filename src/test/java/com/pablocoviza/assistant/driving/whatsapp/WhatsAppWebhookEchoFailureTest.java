package com.pablocoviza.assistant.driving.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.domain.model.BusinessEcho;
import com.pablocoviza.assistant.domain.model.IncomingMessage;
import com.pablocoviza.assistant.support.FakeTelemetry;
import com.pablocoviza.assistant.support.SameThreadExecutorService;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * Si no se puede registrar un eco del negocio, el webhook devuelve 500 para que Meta lo reintente (el eco es
 * idempotente), y no atiende los mensajes del mismo lote: el reintento los traerá junto al eco.
 */
class WhatsAppWebhookEchoFailureTest {

    private static final String APP_SECRET = "secreto-de-prueba";

    private final List<IncomingMessage> attended = new ArrayList<>();
    private final List<BusinessEcho> echoes = new ArrayList<>();

    private WhatsAppWebhookController controller(boolean echoFails) {
        return new WhatsAppWebhookController(
                new WebhookSignatureVerifier(APP_SECRET),
                new IncomingMessageFromWebhookMapper(),
                message -> {
                    attended.add(message);
                    return null;
                },
                new DeliveryStatusFromWebhookMapper(),
                status -> { },
                new BusinessEchoFromWebhookMapper(),
                echo -> {
                    if (echoFails) {
                        throw new IllegalStateException("Firestore caído");
                    }
                    echoes.add(echo);
                },
                new AccountUpdateFromWebhookMapper(),
                update -> { },
                failure -> { },
                new SameThreadExecutorService(),
                new WebhookSettings("token-de-verificacion-de-prueba"),
                new FakeTelemetry());
    }

    @Test
    void siFallaElRegistroDelEcoDevuelve500YNoAtiendeElLote() throws Exception {
        assertThat(controller(true).receive(request(batch()), sign(batch())).getStatusCode())
                .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(attended).isEmpty();
    }

    @Test
    void sinFalloRegistraElEcoYAtiendeElMensaje() throws Exception {
        assertThat(controller(false).receive(request(batch()), sign(batch())).getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(echoes).singleElement().extracting(BusinessEcho::messageId).isEqualTo("wamid.ECO1");
        assertThat(attended).singleElement().extracting(IncomingMessage::messageId).isEqualTo("wamid.CLI1");
    }

    private static MockHttpServletRequest request(byte[] body) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/webhook/whatsapp");
        request.setContent(body);
        return request;
    }

    private static byte[] batch() {
        long now = Instant.now().getEpochSecond();
        return """
                {"object": "whatsapp_business_account", "entry": [
                 {"id": "1", "changes": [{"field": "smb_message_echoes", "value": {
                   "metadata": {"phone_number_id": "1234567890"},
                   "message_echoes": [{"to": "34600000001", "id": "wamid.ECO1", "timestamp": "%d", "type": "text"}]}}]},
                 {"id": "1", "changes": [{"field": "messages", "value": {
                   "metadata": {"phone_number_id": "1234567890"},
                   "messages": [{"from": "34600000001", "id": "wamid.CLI1", "timestamp": "%d", "type": "text",
                                 "text": {"body": "hola"}}]}}]}]}
                """.formatted(now, now).getBytes(StandardCharsets.UTF_8);
    }

    private static String sign(byte[] body) {
        return "sha256=" + HexFormat.of().formatHex(new WebhookSignatureVerifier(APP_SECRET).hmac(body));
    }
}
