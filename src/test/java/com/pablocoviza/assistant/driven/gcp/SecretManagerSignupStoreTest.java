package com.pablocoviza.assistant.driven.gcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.application.port.out.SignupStore.SignupRecord;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.BusinessToken;
import com.pablocoviza.assistant.driven.whatsapp.WhatsAppCloudApiSender;
import com.pablocoviza.assistant.support.StubHttpServer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** La versión nueva del secreto altas por la API REST de Secret Manager, con el cliente HTTP de producción. */
class SecretManagerSignupStoreTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final SignupRecord RECORD = new SignupRecord(new BusinessId("barberia-centro"), "ES", "111", "222",
            new BusinessToken("EAAtoken" + "x".repeat(60)), "123456", true, null, false, Instant.parse("2026-10-28T09:16:40.120Z"));

    private final StubHttpServer server = new StubHttpServer();
    private final SecretManagerSignupStore store = new SecretManagerSignupStore(
            WhatsAppCloudApiSender.restClient(server.baseUrl()), () -> "ya29.token-de-prueba", "acme-wa-prd", "altas");

    @AfterEach
    void tearDown() {
        server.close();
    }

    @Test
    void anadeUnaVersionConElYamlDelAltaYElTokenDeLaAplicacion() {
        server.route("POST", "/v1/projects/acme-wa-prd/secrets/altas:addVersion", 200,
                "{\"name\":\"projects/123/secrets/altas/versions/4\",\"createTime\":\"2026-10-28T09:16:41Z\",\"state\":\"ENABLED\"}");

        String version = store.save(RECORD);

        assertThat(version).isEqualTo("projects/123/secrets/altas/versions/4");
        StubHttpServer.Request request = server.requestLog().getFirst();
        assertThat(request.header("Authorization")).isEqualTo("Bearer ya29.token-de-prueba");
        assertThat(request.header("Content-Type")).startsWith("application/json");
        JsonNode body = JSON.readTree(request.body());
        String yaml = new String(Base64.getDecoder().decode(body.at("/payload/data").asString()), StandardCharsets.UTF_8);
        assertThat(yaml).isEqualTo("""
                # Alta por Embedded Signup del negocio barberia-centro, 2026-10-28T09:16:40Z. La lee infra/scripts/alta-negocio-prd.sh (paso 15). Lleva su token y su PIN: no se imprime.
                negocio: barberia-centro
                pais: ES
                waba-id: "111"
                phone-number-id: "222"
                registrado: true
                codigo-error-registro: null
                coexistencia: false
                pin: "123456"
                access-token: "EAAtoken%s"
                """.formatted("x".repeat(60)));
    }

    @Test
    void unRegistroFallidoDejaSuCodigo() {
        server.route("POST", "/v1/projects/acme-wa-prd/secrets/altas:addVersion", 200, "{\"name\":\"projects/123/secrets/altas/versions/5\"}");

        store.save(new SignupRecord(new BusinessId("barberia-centro"), "ES", "111", "222", RECORD.token(), "654321", false, 133016,
                false, RECORD.at()));

        String yaml = new String(Base64.getDecoder().decode(JSON.readTree(server.lastBody()).at("/payload/data").asString()),
                StandardCharsets.UTF_8);
        assertThat(yaml).contains("registrado: false\n", "codigo-error-registro: 133016\n", "coexistencia: false\n",
                "pin: \"654321\"\n");
    }

    /** Un número que viene de la app WhatsApp Business (coexistencia): registrado ya de antes y sin PIN. */
    @Test
    void unNumeroDeLaAppVaConCoexistenciaYSinPin() {
        server.route("POST", "/v1/projects/acme-wa-prd/secrets/altas:addVersion", 200, "{\"name\":\"projects/123/secrets/altas/versions/6\"}");

        store.save(new SignupRecord(new BusinessId("barberia-centro"), "ES", "111", "222", RECORD.token(), null, true, null, true,
                RECORD.at()));

        String yaml = new String(Base64.getDecoder().decode(JSON.readTree(server.lastBody()).at("/payload/data").asString()),
                StandardCharsets.UTF_8);
        assertThat(yaml).contains("registrado: true\n", "codigo-error-registro: null\n", "coexistencia: true\n", "pin: \"\"\n");
    }

    @Test
    void unRechazoDeGoogleSubeSinElCuerpo() {
        server.respond(403, "{\"error\":{\"code\":403,\"message\":\"Permission denied on resource " + RECORD.token().value() + "\"}}");

        assertThatThrownBy(() -> store.save(RECORD))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("altas")
                .hasMessageNotContaining("EAAtoken")
                .hasNoCause();
    }

    @Test
    void sinNombreDeVersionEsUnError() {
        server.respond(200, "{}");

        assertThatThrownBy(() -> store.save(RECORD)).isInstanceOf(IllegalStateException.class).hasMessageContaining("nombre");
    }
}
