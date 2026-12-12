package com.pablocoviza.assistant.driving.signup;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.service.Invitations;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.driven.gcp.GoogleAccessTokens;
import com.pablocoviza.assistant.support.FakeAiProvider;
import com.pablocoviza.assistant.support.StubHttpServer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * La página de alta de punta a punta: la app entera con el alta encendida, la Graph API de Meta y Secret Manager en
 * un servidor local (el mismo cliente HTTP que producción), y el navegador como lo haría la página. Sin cookies,
 * sin terceros salvo Facebook, y ni el code ni el token en los logs.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "assistant.signup.enabled=true",
        "assistant.signup.config-id=123456789012345",
        "assistant.signup.invitation-key=BwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwc=",
        "assistant.signup.secret-project=acme-wa-test",
        "assistant.whatsapp.app-id=1000000000000001"})
@ActiveProfiles("test")
class SignupIntegrationTest {

    private static final StubHttpServer META = new StubHttpServer();
    private static final String APP_ID = "1000000000000001";
    private static final String TOKEN = "EAAtokenDelNegocio" + "x".repeat(60);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    private int port;

    private final HttpClient http = HttpClient.newHttpClient();
    private final Invitations invitations = new Invitations(key());
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);

    @DynamicPropertySource
    static void stubs(DynamicPropertyRegistry registry) {
        registry.add("assistant.whatsapp.api-base-url", () -> META.baseUrl() + "/v99.0");
        registry.add("assistant.signup.secret-manager-base-url", META::baseUrl);
    }

    @AfterAll
    static void stop() {
        META.close();
    }

    @BeforeEach
    void setUp() {
        appender.start();
        root.addAppender(appender);
        META.route("POST", "/v99.0/oauth/access_token", 200, "{\"access_token\":\"" + TOKEN + "\",\"token_type\":\"bearer\"}");
        META.route("GET", "/v99.0/debug_token", 200, "{\"data\":{\"app_id\":\"" + APP_ID + "\",\"is_valid\":true,\"expires_at\":0,"
                + "\"scopes\":[\"whatsapp_business_management\",\"whatsapp_business_messaging\"],"
                + "\"granular_scopes\":[{\"scope\":\"whatsapp_business_messaging\",\"target_ids\":[\"100000000000111\"]}]}}");
        META.route("GET", "/v99.0/100000000000111/phone_numbers", 200, "{\"data\":[{\"id\":\"100000000000222\"}]}");
        META.route("GET", "/v99.0/100000000000222", 200,
                "{\"is_on_biz_app\":false,\"platform_type\":\"CLOUD_API\",\"id\":\"100000000000222\"}");
        META.route("GET", "/v99.0/100000000000111/subscribed_apps", 200, "{\"data\":[]}");
        META.route("POST", "/v99.0/100000000000111/subscribed_apps", 200, "{\"success\":true}");
        META.route("POST", "/v99.0/100000000000222/register", 200, "{\"success\":true}");
        META.route("POST", "/v1/projects/acme-wa-test/secrets/altas:addVersion", 200,
                "{\"name\":\"projects/123/secrets/altas/versions/2\"}");
    }

    @AfterEach
    void tearDown() {
        root.detachAppender(appender);
    }

    @Test
    void laPaginaSoloCargaLoSuyoYElSdkDeFacebookSinCookies() throws Exception {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(uri("/alta")).GET().build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).get().asString().startsWith("text/html");
        assertThat(response.headers().firstValue("Set-Cookie")).as("sin cookies").isEmpty();
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(response.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
        assertThat(response.headers().firstValue("Referrer-Policy")).contains("no-referrer");
        String csp = response.headers().firstValue("Content-Security-Policy").orElseThrow();
        Matcher nonce = Pattern.compile("script-src 'nonce-([A-Za-z0-9+/=]+)' https://connect\\.facebook\\.net;").matcher(csp);
        assertThat(nonce.find()).as(csp).isTrue();
        assertThat(csp).startsWith("default-src 'none';").contains("frame-ancestors 'none'", "base-uri 'none'");

        String html = response.body();
        assertThat(html).contains("nonce=\"" + nonce.group(1) + "\"", "data-app-id=\"" + APP_ID + "\"",
                "data-config-id=\"123456789012345\"", "data-version=\"v99.0\"", "https://connect.facebook.net/es_ES/sdk.js",
                "featureType: 'whatsapp_business_app_onboarding'", "cookie: false");
        // Lo único de fuera es Facebook: ninguna otra dirección en la página ni en la CSP.
        Matcher hosts = Pattern.compile("https?://([a-z0-9.-]+)").matcher(html + csp);
        while (hosts.find()) {
            assertThat(hosts.group(1)).as(hosts.group()).matches("([a-z]+\\.)?facebook\\.(com|net)");
        }
        assertThat(html).doesNotContain("{{");
    }

    @Test
    void compruebaLaInvitacionYHaceElAltaEntera() throws Exception {
        String invitation = invitations.create(new BusinessId("barberia-centro"), "ES", Instant.now().plusSeconds(3600));
        int exchanges = META.requestsTo("POST", "/v99.0/oauth/access_token").size();
        int subscriptions = META.requestsTo("POST", "/v99.0/100000000000111/subscribed_apps").size();
        int registers = META.requestsTo("POST", "/v99.0/100000000000222/register").size();

        HttpResponse<String> check = post("/alta/comprobar", "{\"invitacion\":\"" + invitation + "\"}");
        assertThat(check.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(check.body()).path("estado").asString()).isEqualTo("ok");
        assertThat(JSON.readTree(check.body()).path("negocio").asString()).isEqualTo("barberia-centro");
        assertThat(check.headers().firstValue("Set-Cookie")).isEmpty();

        String code = "AQBcodeDeEmbeddedSignup";
        HttpResponse<String> done = post("/alta/canje", "{\"invitacion\":\"" + invitation + "\",\"code\":\"" + code
                + "\",\"waba\":\"100000000000111\",\"numero\":\"100000000000222\"}");
        assertThat(done.statusCode()).isEqualTo(200);
        JsonNode body = JSON.readTree(done.body());
        assertThat(body.path("estado").asString()).isEqualTo("ok");
        assertThat(body.path("registrado").asBoolean()).isTrue();

        // Meta: canje, debug_token con el token de app, números, si viene de la app, suscripción y registro; Google:
        // la versión nueva.
        assertThat(META.requestsTo("POST", "/v99.0/oauth/access_token")).hasSize(exchanges + 1)
                .last().extracting(StubHttpServer.Request::body).asString().contains("code=" + code, "client_id=" + APP_ID);
        assertThat(META.requestsTo("GET", "/v99.0/debug_token").getLast().header("Authorization")).startsWith("Bearer " + APP_ID + "|");
        assertThat(META.requestsTo("GET", "/v99.0/100000000000222").getLast().query()).isEqualTo("fields=is_on_biz_app,platform_type");
        assertThat(META.requestsTo("POST", "/v99.0/100000000000111/subscribed_apps")).hasSize(subscriptions + 1);
        assertThat(META.requestsTo("POST", "/v99.0/100000000000222/register")).hasSize(registers + 1);
        StubHttpServer.Request saved = META.requestsTo("POST", "/v1/projects/acme-wa-test/secrets/altas:addVersion").getLast();
        assertThat(saved.header("Authorization")).isEqualTo("Bearer ya29.token-de-prueba");
        String yaml = new String(Base64.getDecoder().decode(JSON.readTree(saved.body()).at("/payload/data").asString()),
                StandardCharsets.UTF_8);
        assertThat(yaml).contains("negocio: barberia-centro\n", "pais: ES\n", "waba-id: \"100000000000111\"\n", "phone-number-id: \"100000000000222\"\n",
                "registrado: true\n", "coexistencia: false\n", "access-token: \"" + TOKEN + "\"\n");

        // La invitación queda gastada.
        HttpResponse<String> again = post("/alta/canje", "{\"invitacion\":\"" + invitation + "\",\"code\":\"AQBotro\"}");
        assertThat(again.statusCode()).isEqualTo(422);
        assertThat(JSON.readTree(again.body()).path("estado").asString()).isEqualTo("invitacion_usada");

        // Ni el code, ni el token, ni la invitación, ni el PIN en los logs; el negocio y el paso, sí.
        String logs = String.join("\n", appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
        assertThat(logs).doesNotContain(code, TOKEN, invitation).contains("Alta de barberia-centro: guardada en projects/123/secrets/altas/versions/2");
        assertThat(logs).doesNotContainPattern("pin[^\\n]*[0-9]{6}");
    }

    /**
     * Un número que viene de la app WhatsApp Business (coexistencia): la guía de Meta dice que no se registra. La
     * página manda solo la cuenta, como en el evento FINISH_WHATSAPP_BUSINESS_APP_ONBOARDING de Meta, que no trae el
     * número.
     */
    @Test
    void unNumeroDeLaAppWhatsAppBusinessNoSeRegistra() throws Exception {
        String invitation = invitations.create(new BusinessId("estudio-nora"), "ES", Instant.now().plusSeconds(3600));
        META.route("GET", "/v99.0/100000000000222", 200,
                "{\"is_on_biz_app\":true,\"platform_type\":\"CLOUD_API\",\"id\":\"100000000000222\"}");
        int registers = META.requestsTo("POST", "/v99.0/100000000000222/register").size();

        HttpResponse<String> done = post("/alta/canje", "{\"invitacion\":\"" + invitation
                + "\",\"code\":\"AQBcodeDeLaApp\",\"waba\":\"100000000000111\"}");

        assertThat(done.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(done.body()).path("registrado").asBoolean()).isTrue();
        assertThat(META.requestsTo("POST", "/v99.0/100000000000222/register")).as("sin registro").hasSize(registers);
        StubHttpServer.Request saved = META.requestsTo("POST", "/v1/projects/acme-wa-test/secrets/altas:addVersion").getLast();
        String yaml = new String(Base64.getDecoder().decode(JSON.readTree(saved.body()).at("/payload/data").asString()),
                StandardCharsets.UTF_8);
        assertThat(yaml).contains("negocio: estudio-nora\n", "phone-number-id: \"100000000000222\"\n", "registrado: true\n",
                "coexistencia: true\n", "pin: \"\"\n");
    }

    /**
     * El número que elige el negocio ya es de otro negocio dado de alta (aquí, el de la demo del contexto de test,
     * estudio-nora): 422, nada guardado ni suscrito ni registrado, y la invitación sigue valiendo.
     */
    @Test
    void unNumeroQueYaEsDeOtroNegocioSeRechazaYLaInvitacionSigueValiendo() throws Exception {
        String invitation = invitations.create(new BusinessId("barberia-centro"), "ES", Instant.now().plusSeconds(3600));
        META.route("GET", "/v99.0/100000000000111/phone_numbers", 200, "{\"data\":[{\"id\":\"1234567890\"}]}");
        int versions = META.requestsTo("POST", "/v1/projects/acme-wa-test/secrets/altas:addVersion").size();
        int subscriptions = META.requestsTo("POST", "/v99.0/100000000000111/subscribed_apps").size();

        HttpResponse<String> rejected = post("/alta/canje", "{\"invitacion\":\"" + invitation
                + "\",\"code\":\"AQBcodeDeOtroNegocio\",\"waba\":\"100000000000111\",\"numero\":\"1234567890\"}");

        assertThat(rejected.statusCode()).isEqualTo(422);
        assertThat(JSON.readTree(rejected.body()).path("estado").asString()).isEqualTo("numero_de_otro_negocio");
        assertThat(META.requestsTo("POST", "/v1/projects/acme-wa-test/secrets/altas:addVersion")).as("nada guardado").hasSize(versions);
        assertThat(META.requestsTo("POST", "/v99.0/100000000000111/subscribed_apps")).as("nada suscrito").hasSize(subscriptions);
        assertThat(JSON.readTree(post("/alta/comprobar", "{\"invitacion\":\"" + invitation + "\"}").body())
                .path("estado").asString()).as("la invitación sigue valiendo").isEqualTo("ok");
        String logs = String.join("\n", appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
        assertThat(logs).doesNotContain("1234567890", "AQBcodeDeOtroNegocio", invitation);
    }

    /**
     * Meta rechaza el número en su ventana (el error #2655111 del 29/10) y no devuelve ningún code: la página avisa con
     * el paso y el código y le llega a Pablo, sin gastar la invitación ni tocar Meta. La invitación no va a los logs.
     */
    @Test
    void laVentanaDeMetaCerradaConUnErrorDejaRastroYAvisaAPablo() throws Exception {
        String invitation = invitations.create(new BusinessId("estudio-lola"), "ES", Instant.now().plusSeconds(3600));
        int exchanges = META.requestsTo("POST", "/v99.0/oauth/access_token").size();

        HttpResponse<String> notice = post("/alta/aviso", "{\"invitacion\":\"" + invitation
                + "\",\"paso\":\"PHONE_NUMBER_SETUP\",\"error\":2655111}");

        assertThat(notice.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(notice.body()).path("estado").asString()).isEqualTo("ok");
        assertThat(notice.headers().firstValue("Set-Cookie")).isEmpty();
        assertThat(JSON.readTree(post("/alta/comprobar", "{\"invitacion\":\"" + invitation + "\"}").body())
                .path("estado").asString()).as("la invitación sigue valiendo").isEqualTo("ok");
        assertThat(META.requestsTo("POST", "/v99.0/oauth/access_token")).as("sin tocar Meta").hasSize(exchanges);
        String logs = String.join("\n", appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
        assertThat(logs).contains("AVISO_OPERADOR negocio=estudio-lola tipo=ventana_alta")
                .contains("2655111", "PHONE_NUMBER_SETUP").doesNotContain(invitation);

        // Sin código es que el negocio la cerró: 200 y solo el evento. Con una invitación que no vale, 422; con un paso que
        // no tiene la forma, 400.
        assertThat(post("/alta/aviso", "{\"invitacion\":\"" + invitation + "\"}").statusCode()).isEqualTo(200);
        String forged = invitation.replace("estudio-lola", "estudio-lol");
        HttpResponse<String> bad = post("/alta/aviso", "{\"invitacion\":\"" + forged + "\",\"error\":100}");
        assertThat(bad.statusCode()).isEqualTo(422);
        assertThat(JSON.readTree(bad.body()).path("estado").asString()).isEqualTo("invitacion_invalida");
        assertThat(post("/alta/aviso", "{\"invitacion\":\"" + invitation + "\",\"paso\":\"no vale\"}").statusCode())
                .isEqualTo(400);
    }

    @Test
    void unaInvitacionQueNoValeSeDiceYNoLlamaAMeta() throws Exception {
        int before = META.requestsTo("POST", "/v99.0/oauth/access_token").size();
        String expired = invitations.create(new BusinessId("barberia-centro"), "ES", Instant.now().minusSeconds(60));

        HttpResponse<String> check = post("/alta/comprobar", "{\"invitacion\":\"" + expired + "\"}");
        assertThat(check.statusCode()).isEqualTo(422);
        assertThat(JSON.readTree(check.body()).path("estado").asString()).isEqualTo("invitacion_caducada");

        HttpResponse<String> forged = post("/alta/canje", "{\"invitacion\":\"" + expired.replace("barberia-centro", "barberia-centr")
                + "\",\"code\":\"AQBcode\"}");
        assertThat(forged.statusCode()).isEqualTo(422);
        assertThat(JSON.readTree(forged.body()).path("estado").asString()).isEqualTo("invitacion_invalida");

        assertThat(post("/alta/canje", "{\"invitacion\":\"" + expired + "\"}").statusCode()).as("sin code").isEqualTo(400);
        assertThat(post("/alta/canje", "{\"invitacion\":\"" + expired + "\",\"code\":\"AQB\",\"waba\":\"no\"}").statusCode())
                .as("waba que no son cifras").isEqualTo(400);
        assertThat(post("/alta/comprobar", "no es json").statusCode()).isEqualTo(400);
        assertThat(post("/alta/comprobar", "{\"invitacion\":\"" + "a".repeat(9000) + "\"}").statusCode()).isEqualTo(400);
        assertThat(META.requestsTo("POST", "/v99.0/oauth/access_token")).hasSize(before);
    }

    @Test
    void siMetaRechazaElCodeLaInvitacionSigueValiendo() throws Exception {
        String invitation = invitations.create(new BusinessId("estudio-nora"), "ES", Instant.now().plusSeconds(3600));
        int versions = META.requestsTo("POST", "/v1/projects/acme-wa-test/secrets/altas:addVersion").size();
        META.route("POST", "/v99.0/oauth/access_token", 400,
                "{\"error\":{\"message\":\"This authorization code has expired.\",\"type\":\"OAuthException\",\"code\":100}}");

        HttpResponse<String> rejected = post("/alta/canje", "{\"invitacion\":\"" + invitation + "\",\"code\":\"AQBviejo\"}");

        assertThat(rejected.statusCode()).isEqualTo(422);
        assertThat(JSON.readTree(rejected.body()).path("estado").asString()).isEqualTo("canje_fallido");
        assertThat(JSON.readTree(post("/alta/comprobar", "{\"invitacion\":\"" + invitation + "\"}").body())
                .path("estado").asString()).isEqualTo("ok");
        assertThat(META.requestsTo("POST", "/v1/projects/acme-wa-test/secrets/altas:addVersion")).as("nada guardado").hasSize(versions);
    }

    private HttpResponse<String> post(String path, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(uri(path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build(), HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private static byte[] key() {
        byte[] key = new byte[32];
        Arrays.fill(key, (byte) 7);
        return key;
    }

    @TestConfiguration
    static class TestBeans {

        @Bean
        List<AiProvider> aiProviders() {
            return List.of(new FakeAiProvider("claude-vertex"));
        }

        @Bean
        GoogleAccessTokens googleAccessTokens() {
            return () -> "ya29.token-de-prueba";
        }
    }
}
