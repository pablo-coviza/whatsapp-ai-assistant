package com.pablocoviza.assistant.driven.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.application.port.out.WhatsAppSendException;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.OutgoingMessage;
import com.pablocoviza.assistant.support.StubHttpServer;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import com.pablocoviza.assistant.domain.model.TemplateMessage;

class WhatsAppCloudApiSenderTest {

    private static final Business BUSINESS = new Business(
            new BusinessId("estudio-nora"), "Estudio Nora", "1234567890", "instrucciones", "fallback");
    private static final ContactId TO = new ContactId("34600000001");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final StubHttpServer server = new StubHttpServer();
    private final WhatsAppCloudApiSender sender = new WhatsAppCloudApiSender(
            RestClient.builder().baseUrl(server.baseUrl() + "/v99.0").build(),
            Map.of("1234567890", "token"));

    @AfterEach
    void tearDown() {
        server.close();
    }

    @Test
    void mandaElTextoAlNumeroDelNegocio() {
        server.respond(200, "{\"messaging_product\":\"whatsapp\",\"contacts\":[{\"input\":\"34600000001\","
                + "\"wa_id\":\"34600000001\"}],\"messages\":[{\"id\":\"wamid.salida\"}]}");

        assertThat(sender.sendText(BUSINESS, TO, "La limpieza facial son 45 €.")).contains("wamid.salida");

        assertThat(server.lastPath()).isEqualTo("/v99.0/1234567890/messages");
        assertThat(server.lastBody())
                .contains("\"messaging_product\":\"whatsapp\"")
                .contains("\"to\":\"34600000001\"")
                .contains("\"body\":\"La limpieza facial son 45 €.\"");
    }

    /** Botones y listas con la forma de la documentación de Meta de mensajes interactivos (21/10/2026). */
    @Test
    void mandaBotonesYListas() {
        server.respond(200, "{\"messages\":[{\"id\":\"wamid.botones\"}]}");

        assertThat(sender.sendInteractive(BUSINESS, TO, new OutgoingMessage.Buttons("¿Te la reservo?", List.of(
                new OutgoingMessage.Button("v1|ok|abc", "Reservar"), new OutgoingMessage.Button("v1|no|abc", "No, gracias")))))
                .contains("wamid.botones");
        JsonNode buttons = JSON.readTree(server.lastBody());
        assertThat(buttons.path("type").asString()).isEqualTo("interactive");
        assertThat(buttons.path("to").asString()).isEqualTo("34600000001");
        assertThat(buttons.at("/interactive/type").asString()).isEqualTo("button");
        assertThat(buttons.at("/interactive/body/text").asString()).isEqualTo("¿Te la reservo?");
        assertThat(buttons.at("/interactive/action/buttons/0/type").asString()).isEqualTo("reply");
        assertThat(buttons.at("/interactive/action/buttons/0/reply/id").asString()).isEqualTo("v1|ok|abc");
        assertThat(buttons.at("/interactive/action/buttons/1/reply/title").asString()).isEqualTo("No, gracias");

        server.respond(200, "{\"messages\":[{\"id\":\"wamid.lista\"}]}");
        sender.sendInteractive(BUSINESS, TO, new OutgoingMessage.ListMenu("Elige la hora:", "Ver horas", "Horas libres", List.of(
                new OutgoingMessage.Row("v1|hora|s01|2026-10-27T1030", "10:30", "Hasta las 11:00"),
                new OutgoingMessage.Row("v1|horas|s01|2026-10-27|1300", "Más horas", null))));
        JsonNode list = JSON.readTree(server.lastBody());
        assertThat(list.at("/interactive/type").asString()).isEqualTo("list");
        assertThat(list.at("/interactive/action/button").asString()).isEqualTo("Ver horas");
        assertThat(list.at("/interactive/action/sections/0/title").asString()).isEqualTo("Horas libres");
        assertThat(list.at("/interactive/action/sections/0/rows/0/id").asString()).isEqualTo("v1|hora|s01|2026-10-27T1030");
        assertThat(list.at("/interactive/action/sections/0/rows/0/description").asString()).isEqualTo("Hasta las 11:00");
        assertThat(list.at("/interactive/action/sections/0/rows/1").has("description")).as("sin descripción, sin campo").isFalse();
    }

    @Test
    void recortaLosTextosDeMasDe4096Caracteres() {
        server.respond(200, "{}");

        sender.sendText(BUSINESS, TO, "a".repeat(5000));

        assertThat(server.lastBody()).contains("a".repeat(4096) + "\"").doesNotContain("a".repeat(4097));
    }

    @Test
    void sinIdEnLaRespuestaNoHayWamid() {
        server.respond(200, "{}");

        assertThat(sender.sendText(BUSINESS, TO, "hola")).isEmpty();
    }

    @Test
    void unErrorDeMetaSeClasificaConSuCodigoYSinElCuerpo() {
        server.respond(400, "{\"error\":{\"message\":\"Re-engagement message to 34600000001\",\"code\":131047}}");

        assertThatThrownBy(() -> sender.sendText(BUSINESS, TO, "hola"))
                .isInstanceOf(WhatsAppSendException.class)
                .hasMessageNotContaining("34600000001")
                .hasNoCause()
                .satisfies(e -> {
                    WhatsAppSendException failure = (WhatsAppSendException) e;
                    assertThat(failure.kind()).isEqualTo(WhatsAppSendException.Kind.ERROR_CLIENTE);
                    assertThat(failure.metaErrorCode()).isEqualTo(131047);
                });
    }

    /**
     * Un token anulado: Meta contesta 401 con WWW-Authenticate y el código 190 en el cuerpo (visto en staging el
     * 23/10/2026, cuando el evento salió sin código). Con el cliente HTTP de producción.
     */
    @Test
    void unTokenAnuladoSeClasificaConSuCodigo() {
        WhatsAppCloudApiSender production = new WhatsAppCloudApiSender(
                WhatsAppCloudApiSender.restClient(server.baseUrl() + "/v99.0"), Map.of("1234567890", "token"));
        server.respond(401, "{\"error\":{\"message\":\"Error validating access token: The session has been invalidated\","
                + "\"type\":\"OAuthException\",\"code\":190,\"error_subcode\":460}}",
                Map.of("WWW-Authenticate", "OAuth \"Facebook Platform\" \"invalid_token\" \"Error validating access token\""));

        assertThatThrownBy(() -> production.sendText(BUSINESS, TO, "hola"))
                .isInstanceOf(WhatsAppSendException.class)
                .satisfies(e -> {
                    WhatsAppSendException failure = (WhatsAppSendException) e;
                    assertThat(failure.kind()).isEqualTo(WhatsAppSendException.Kind.ERROR_CLIENTE);
                    assertThat(failure.metaErrorCode()).isEqualTo(190);
                });
    }

    @Test
    void unErrorDelServidorDeMetaSinCodigo() {
        server.respond(500, "no es json");

        assertThatThrownBy(() -> sender.sendText(BUSINESS, TO, "hola"))
                .isInstanceOf(WhatsAppSendException.class)
                .satisfies(e -> {
                    WhatsAppSendException failure = (WhatsAppSendException) e;
                    assertThat(failure.kind()).isEqualTo(WhatsAppSendException.Kind.ERROR_SERVIDOR);
                    assertThat(failure.metaErrorCode()).isNull();
                });
    }

    @Test
    void fallaSiElNegocioNoTieneToken() {
        Business other = new Business(new BusinessId("otro"), "Otro", "999", "i", "f");

        assertThatThrownBy(() -> sender.sendText(other, TO, "hola")).isInstanceOf(IllegalStateException.class);
    }

    /** Una plantilla con la forma de la documentación de Meta (26/10/2026): cuerpo y botones de respuesta rápida. */
    @Test
    void mandaUnaPlantillaConSusVariablesYLosPayloadsDeSusBotones() {
        server.respond(200, "{\"messaging_product\":\"whatsapp\",\"messages\":[{\"id\":\"wamid.plantilla\"}]}");

        assertThat(sender.sendTemplate(BUSINESS, TO, new TemplateMessage("recordatorio_cita_v1", "es_ES",
                List.of("Corte caballero", "martes 27 de octubre", "10:00"),
                List.of("v1|asiste|a1", "v1|camb|a1", "v1|canc|a1")))).contains("wamid.plantilla");

        JsonNode body = JSON.readTree(server.lastBody());
        assertThat(body.path("type").asString()).isEqualTo("template");
        JsonNode template = body.path("template");
        assertThat(template.path("name").asString()).isEqualTo("recordatorio_cita_v1");
        assertThat(template.path("language").path("code").asString()).isEqualTo("es_ES");
        JsonNode components = template.path("components");
        assertThat(components.size()).isEqualTo(4);
        assertThat(components.get(0).path("type").asString()).isEqualTo("body");
        assertThat(components.get(0).path("parameters").get(1).path("text").asString()).isEqualTo("martes 27 de octubre");
        assertThat(components.get(2).path("type").asString()).isEqualTo("button");
        assertThat(components.get(2).path("sub_type").asString()).isEqualTo("quick_reply");
        assertThat(components.get(2).path("index").asString()).isEqualTo("1");
        assertThat(components.get(2).path("parameters").get(0).path("payload").asString()).isEqualTo("v1|camb|a1");
        assertThat(server.lastBody()).doesNotContain("\"text\":\"Allí");
    }
}
