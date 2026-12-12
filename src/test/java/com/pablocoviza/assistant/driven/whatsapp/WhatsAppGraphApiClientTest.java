package com.pablocoviza.assistant.driven.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.application.port.out.GraphApiException;
import com.pablocoviza.assistant.application.port.out.MetaGraphApi.PhoneNumberInfo;
import com.pablocoviza.assistant.application.port.out.MetaGraphApi.TokenInfo;
import com.pablocoviza.assistant.domain.model.BusinessToken;
import com.pablocoviza.assistant.support.StubHttpServer;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * La Graph API del alta con el cliente HTTP de producción contra un servidor local, con las respuestas con la forma
 * de la documentación de Meta (Embedded Signup, debug_token, phone_numbers, subscribed_apps y register, leída el
 * 27/10/2026).
 */
class WhatsAppGraphApiClientTest {

    private static final String APP_ID = "1000000000000001";
    private static final String APP_SECRET = "0000000000000000000000000000abcd";
    private static final BusinessToken TOKEN = new BusinessToken("EAAtokenDelNegocio" + "x".repeat(60));
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final StubHttpServer server = new StubHttpServer();
    private final WhatsAppGraphApiClient client = new WhatsAppGraphApiClient(
            WhatsAppCloudApiSender.restClient(server.baseUrl() + "/v99.0"), APP_ID, APP_SECRET);

    @AfterEach
    void tearDown() {
        server.close();
    }

    @Test
    void canjeaElCodePorElTokenDelNegocioConElAppSecretEnElCuerpoNoEnLaUrl() {
        server.route("POST", "/v99.0/oauth/access_token", 200,
                "{\"access_token\":\"" + TOKEN.value() + "\",\"token_type\":\"bearer\"}");

        BusinessToken token = client.exchangeCode("AQBcode123");

        assertThat(token).isEqualTo(TOKEN);
        assertThat(token.toString()).doesNotContain("EAA");
        StubHttpServer.Request request = server.requestLog().getFirst();
        assertThat(request.query()).isNull();
        assertThat(request.header("Content-Type")).startsWith("application/x-www-form-urlencoded");
        String body = URLDecoder.decode(request.body(), StandardCharsets.UTF_8);
        assertThat(body).contains("client_id=" + APP_ID, "client_secret=" + APP_SECRET, "code=AQBcode123");
    }

    @Test
    void unCanjeSinTokenEsUnaRespuestaInesperada() {
        server.route("POST", "/v99.0/oauth/access_token", 200, "{\"token_type\":\"bearer\"}");

        assertThatThrownBy(() -> client.exchangeCode("AQBcode123"))
                .isInstanceOf(GraphApiException.class)
                .satisfies(e -> assertThat(((GraphApiException) e).kind()).isEqualTo(GraphApiException.Kind.RESPUESTA_INESPERADA));
    }

    /** Un code caducado: Meta contesta 400 con el código 100 (visto en la documentación de errores de OAuth). */
    @Test
    void unCodeCaducadoLlegaConSuCodigoYSinElCuerpo() {
        server.route("POST", "/v99.0/oauth/access_token", 400,
                "{\"error\":{\"message\":\"This authorization code has expired.\",\"type\":\"OAuthException\",\"code\":100,"
                        + "\"error_subcode\":36007}}");

        assertThatThrownBy(() -> client.exchangeCode("AQBviejo"))
                .isInstanceOf(GraphApiException.class)
                .hasMessage(null)
                .hasNoCause()
                .satisfies(e -> {
                    GraphApiException failure = (GraphApiException) e;
                    assertThat(failure.kind()).isEqualTo(GraphApiException.Kind.ERROR_CLIENTE);
                    assertThat(failure.metaErrorCode()).isEqualTo(100);
                    assertThat(failure.toString()).doesNotContain("expired");
                });
    }

    @Test
    void debugTokenConElTokenDeAppEnLaCabeceraYLasWabaDeLosPermisosGranulares() {
        server.route("GET", "/v99.0/debug_token", 200, "{\"data\":{\"app_id\":\"" + APP_ID + "\",\"type\":\"USER\","
                + "\"application\":\"Asistente Pablo Coviza\",\"expires_at\":0,\"is_valid\":true,"
                + "\"scopes\":[\"whatsapp_business_management\",\"whatsapp_business_messaging\",\"public_profile\"],"
                + "\"granular_scopes\":[{\"scope\":\"whatsapp_business_management\",\"target_ids\":[\"111\"]},"
                + "{\"scope\":\"whatsapp_business_messaging\",\"target_ids\":[\"111\",\"222\"]}],\"user_id\":\"9\"}}");

        TokenInfo info = client.debugToken(TOKEN);

        assertThat(info.valid()).isTrue();
        assertThat(info.appId()).isEqualTo(APP_ID);
        assertThat(info.hasWhatsAppScopes()).isTrue();
        assertThat(info.wabaIds()).containsExactlyInAnyOrder("111", "222");
        assertThat(info.expiresAt()).isZero();
        assertThat(info.reaches("111")).isTrue();
        assertThat(info.reaches("333")).isFalse();
        StubHttpServer.Request request = server.requestLog().getFirst();
        assertThat(request.header("Authorization")).isEqualTo("Bearer " + APP_ID + "|" + APP_SECRET);
        assertThat(request.query()).isEqualTo("input_token=" + TOKEN.value()).doesNotContain(APP_SECRET);
    }

    @Test
    void unTokenSinPermisosGranularesLlegaATodoYUnoNoValidoSeDice() {
        server.route("GET", "/v99.0/debug_token", 200, "{\"data\":{\"app_id\":\"999\",\"is_valid\":false,"
                + "\"scopes\":[\"whatsapp_business_management\"],\"error\":{\"code\":190,\"message\":\"Invalid OAuth access token.\"}}}");

        TokenInfo info = client.debugToken(TOKEN);

        assertThat(info.valid()).isFalse();
        assertThat(info.appId()).isEqualTo("999");
        assertThat(info.hasWhatsAppScopes()).isFalse();
        assertThat(info.wabaIds()).isEmpty();
        assertThat(info.reaches("111")).as("sin lista no se puede negar").isTrue();
        assertThat(info.expiresAt()).isNull();
    }

    @Test
    void listaLosNumerosDeLaWabaConElTokenDelNegocio() {
        server.route("GET", "/v99.0/111/phone_numbers", 200, "{\"data\":[{\"id\":\"1000000000000002\"},{\"id\":\"777\"}],"
                + "\"paging\":{\"cursors\":{\"before\":\"a\",\"after\":\"b\"}}}");

        assertThat(client.phoneNumbersOf("111", TOKEN)).containsExactly("1000000000000002", "777");
        StubHttpServer.Request request = server.requestLog().getFirst();
        assertThat(request.header("Authorization")).isEqualTo("Bearer " + TOKEN.value());
        assertThat(request.query()).isEqualTo("fields=id&limit=100");
    }

    @Test
    void sabeSiLaAppEstaSuscritaYLaSuscribe() {
        server.route("GET", "/v99.0/111/subscribed_apps", 200, "{\"data\":[{\"whatsapp_business_api_data\":"
                + "{\"id\":\"" + APP_ID + "\",\"name\":\"Asistente Pablo Coviza\",\"link\":\"https://www.facebook.com/games/?app_id=1\"}}]}");
        server.route("GET", "/v99.0/222/subscribed_apps", 200, "{\"data\":[]}");
        server.route("POST", "/v99.0/222/subscribed_apps", 200, "{\"success\":true}");

        assertThat(client.isAppSubscribed("111", TOKEN)).isTrue();
        assertThat(client.isAppSubscribed("222", TOKEN)).isFalse();
        client.subscribeApp("222", TOKEN);

        assertThat(server.requestsTo("POST", "/v99.0/222/subscribed_apps")).singleElement()
                .extracting(r -> r.header("Authorization")).isEqualTo("Bearer " + TOKEN.value());
    }

    /** Si el número viene de la app WhatsApp Business (coexistencia), con la respuesta de la guía de Meta del 28/10/2026. */
    @Test
    void diceSiElNumeroVieneDeLaAppWhatsAppBusiness() {
        server.route("GET", "/v99.0/1000000000000002", 200,
                "{\"is_on_biz_app\":true,\"platform_type\":\"CLOUD_API\",\"id\":\"1000000000000002\"}");

        PhoneNumberInfo info = client.phoneNumber("1000000000000002", TOKEN);

        assertThat(info).isEqualTo(new PhoneNumberInfo(true, "CLOUD_API"));
        StubHttpServer.Request request = server.requestLog().getFirst();
        assertThat(request.header("Authorization")).isEqualTo("Bearer " + TOKEN.value());
        assertThat(request.query()).isEqualTo("fields=is_on_biz_app,platform_type");
    }

    @Test
    void sinEsosCamposElNumeroNoVieneDeLaApp() {
        server.route("GET", "/v99.0/777", 200, "{\"id\":\"777\"}");

        assertThat(client.phoneNumber("777", TOKEN)).isEqualTo(new PhoneNumberInfo(false, null));
    }

    @Test
    void registraElNumeroConElPinYLaFormaDeMeta() {
        server.route("POST", "/v99.0/1000000000000002/register", 200, "{\"success\":true}");

        client.registerNumber("1000000000000002", "123456", TOKEN);

        StubHttpServer.Request request = server.requestsTo("POST", "/v99.0/1000000000000002/register").getFirst();
        JsonNode body = JSON.readTree(request.body());
        assertThat(body.path("messaging_product").asString()).isEqualTo("whatsapp");
        assertThat(body.path("pin").asString()).isEqualTo("123456");
        assertThat(request.header("Content-Type")).startsWith("application/json");
    }

    /** Demasiados registros (133016, 10 cada 72 h) o un PIN que no cuadra (133005): código y nada más. */
    @Test
    void unRegistroRechazadoLlegaConSuCodigo() {
        server.route("POST", "/v99.0/1000000000000002/register", 400,
                "{\"error\":{\"message\":\"(#133016) Registration limit reached for +34 600 00 00 01\",\"code\":133016}}");

        assertThatThrownBy(() -> client.registerNumber("1000000000000002", "123456", TOKEN))
                .isInstanceOf(GraphApiException.class)
                .satisfies(e -> {
                    assertThat(((GraphApiException) e).metaErrorCode()).isEqualTo(133016);
                    assertThat(e.toString()).doesNotContain("600");
                });
    }

    @Test
    void sinSuccessEsUnaRespuestaInesperada() {
        server.route("POST", "/v99.0/111/subscribed_apps", 200, "{\"success\":false}");

        assertThatThrownBy(() -> client.subscribeApp("111", TOKEN))
                .isInstanceOf(GraphApiException.class)
                .satisfies(e -> assertThat(((GraphApiException) e).kind()).isEqualTo(GraphApiException.Kind.RESPUESTA_INESPERADA));
    }

    @Test
    void unErrorDelServidorYUnCuerpoQueNoEsJsonSeClasifican() {
        server.respond(500, "no es json");
        assertThatThrownBy(() -> client.phoneNumbersOf("111", TOKEN))
                .isInstanceOf(GraphApiException.class)
                .satisfies(e -> assertThat(((GraphApiException) e).kind()).isEqualTo(GraphApiException.Kind.ERROR_SERVIDOR));

        server.respond(200, "no es json", Map.of());
        assertThatThrownBy(() -> client.isAppSubscribed("111", TOKEN))
                .isInstanceOf(GraphApiException.class)
                .satisfies(e -> assertThat(((GraphApiException) e).kind()).isEqualTo(GraphApiException.Kind.RESPUESTA_INESPERADA));
    }

    /** Un token anulado, como lo contesta Meta (401 con WWW-Authenticate y el 190 en el cuerpo). */
    @Test
    void unTokenAnuladoLlegaConSuCodigo() {
        server.respond(401, "{\"error\":{\"message\":\"Error validating access token: The session has been invalidated\","
                + "\"type\":\"OAuthException\",\"code\":190,\"error_subcode\":460}}",
                Map.of("WWW-Authenticate", "OAuth \"Facebook Platform\" \"invalid_token\" \"Error validating access token\""));

        assertThatThrownBy(() -> client.phoneNumbersOf("111", TOKEN))
                .isInstanceOf(GraphApiException.class)
                .satisfies(e -> assertThat(((GraphApiException) e).metaErrorCode()).isEqualTo(190));
    }

    @Test
    void sinServidorEsUnTimeout() {
        WhatsAppGraphApiClient sinServidor = new WhatsAppGraphApiClient(
                WhatsAppCloudApiSender.restClient("http://127.0.0.1:1/v99.0"), APP_ID, APP_SECRET);

        assertThatThrownBy(() -> sinServidor.debugToken(TOKEN))
                .isInstanceOf(GraphApiException.class)
                .satisfies(e -> assertThat(((GraphApiException) e).kind()).isEqualTo(GraphApiException.Kind.TIMEOUT));
    }
}
