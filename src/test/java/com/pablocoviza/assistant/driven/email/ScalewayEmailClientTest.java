package com.pablocoviza.assistant.driven.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.support.StubHttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/** RestClient real contra un servidor local, con la misma petición que se probó contra Scaleway. */
class ScalewayEmailClientTest {

    private static final String BASE_PATH = "/transactional-email/v1alpha1/regions/fr-par";
    private static final ScalewayEmailClient.Email EMAIL = new ScalewayEmailClient.Email(
            "negocio@example.com", "Asistente de Estudio Nora", "Asunto", "Texto", "<p>Texto</p>");

    private final StubHttpServer server = new StubHttpServer();
    private final ScalewayEmailClient client = client(server.baseUrl());

    @AfterEach
    void tearDown() {
        server.close();
    }

    @Test
    void mandaElCorreoConLaClaveEnLaCabecera() {
        server.respond(200, "{\"emails\":[{\"id\":\"1\",\"status\":\"sending\"}]}");

        client.send(EMAIL);

        assertThat(server.lastPath()).isEqualTo(BASE_PATH + "/emails");
        assertThat(server.lastHeader("X-Auth-Token")).isEqualTo("clave-de-prueba");
        assertThat(server.lastBody())
                .contains("\"project_id\":\"proyecto-1\"")
                .contains("\"from\":{")
                .contains("\"email\":\"avisos@avisos.example.com\"")
                .contains("\"name\":\"Asistente de Estudio Nora\"")
                .contains("\"to\":[{\"email\":\"negocio@example.com\"}]")
                .contains("\"subject\":\"Asunto\"")
                .contains("\"text\":\"Texto\"")
                .contains("\"html\":\"<p>Texto</p>\"");
    }

    /**
     * Lo que contesta Scaleway al aceptar un correo: de ahí solo salen el principio de su id y su estado, para poder
     * seguirle la pista en Scaleway. El destinatario y el asunto, que también vienen, no se devuelven.
     */
    @Test
    void devuelveElPrincipioDelIdYElEstadoQueContestaScaleway() {
        server.respond(200, """
                {"emails":[{"id":"9ed0c1f5-2f4b-4f1f-9a57-123456789012","message_id":"0c1f5@avisos.example.com",
                  "project_id":"proyecto-1","mail_from":"avisos@avisos.example.com","mail_rcpt":"negocio@example.com",
                  "rcpt_to":"negocio@example.com","rcpt_type":"to","subject":"Asunto","status":"new","try_count":0,
                  "last_tries":[],"flags":[]}]}""");

        ScalewayEmailClient.Receipt receipt = client.send(EMAIL);

        assertThat(receipt).isEqualTo(new ScalewayEmailClient.Receipt("9ed0c1f5", "new"));
        assertThat(receipt.toString()).doesNotContain("negocio@example.com", "Asunto", "123456789012");
    }

    /** Un 200 es un correo aceptado aunque la respuesta no se entienda: no es un error, solo no se sabe el id. */
    @Test
    void unaRespuestaQueNoSeEntiendeNoEsUnErrorYDejaElReciboSinDatos() {
        for (String body : new String[] {"{}", "{\"emails\":[]}", "{\"emails\":[{}]}", "no es JSON", "",
                "{\"emails\":[{\"id\":123456789012,\"status\":{\"x\":1}}]}"}) {
            server.respond(200, body);

            assertThat(client.send(EMAIL)).as(body).isEqualTo(new ScalewayEmailClient.Receipt("-", "-"));
        }
    }

    /** Lo que vuelve va al log: solo hexadecimal en el id (8 caracteres) y solo [a-z_] en el estado (20). */
    @Test
    void elReciboNoDejaPasarNadaQueNoSeaUnIdOUnEstado() {
        server.respond(200, "{\"emails\":[{\"id\":\"34677777777 <b>\",\"status\":\"Sent to negocio@example.com 677777777\"}]}");

        assertThat(client.send(EMAIL)).isEqualTo(new ScalewayEmailClient.Receipt("34677777", "senttonegocioexample"));
    }

    @Test
    void unErrorHttpNoLlevaElCuerpoDeLaRespuesta() {
        server.respond(400, "{\"message\":\"invalid recipient negocio@example.com\"}");

        assertThatThrownBy(() -> client.send(EMAIL))
                .isInstanceOf(ScalewayEmailClient.EmailSendException.class)
                .hasMessage("Scaleway respondió 400")
                .hasNoCause();
    }

    @Test
    void unErrorDelServidorTambienSeConvierte() {
        server.respond(503, "{}");

        assertThatThrownBy(() -> client.send(EMAIL))
                .isInstanceOf(ScalewayEmailClient.EmailSendException.class)
                .hasMessage("Scaleway respondió 503");
    }

    @Test
    void sinConexionSeConvierteEnUnErrorPropio() {
        String baseUrl = server.baseUrl();
        server.close();

        assertThatThrownBy(() -> client(baseUrl).send(EMAIL))
                .isInstanceOf(ScalewayEmailClient.EmailSendException.class)
                .hasMessage("Sin respuesta de Scaleway a tiempo")
                .hasNoCause();
    }

    private static ScalewayEmailClient client(String baseUrl) {
        return new ScalewayEmailClient(RestClient.builder().baseUrl(baseUrl + BASE_PATH).build(),
                "clave-de-prueba", "proyecto-1", "avisos@avisos.example.com");
    }
}
