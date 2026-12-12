package com.pablocoviza.assistant.driven.gcp;

import com.pablocoviza.assistant.application.port.out.SignupStore;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Cada alta, como una versión nueva del secreto «altas» de Secret Manager, por su API REST
 * (projects.secrets.addVersion) con el token de la aplicación: solo necesita el permiso de añadir versiones. El
 * contenido es un YAML plano que lee infra/scripts/alta-negocio-prd.sh para cerrar el alta (paso 15 de
 * infra/README.md). Un fallo llega como excepción sin el cuerpo de Google.
 */
public class SecretManagerSignupStore implements SignupStore {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RestClient restClient;
    private final GoogleAccessTokens tokens;
    private final String project;
    private final String secret;

    public SecretManagerSignupStore(RestClient restClient, GoogleAccessTokens tokens, String project, String secret) {
        this.restClient = restClient;
        this.tokens = tokens;
        this.project = project;
        this.secret = secret;
    }

    @Override
    public String save(SignupRecord record) {
        String payload = Base64.getEncoder().encodeToString(yaml(record).getBytes(StandardCharsets.UTF_8));
        String body;
        try {
            body = restClient.post()
                    .uri("/v1/projects/{project}/secrets/{secret}:addVersion", project, secret)
                    .headers(headers -> headers.setBearerAuth(tokens.token()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("payload", Map.of("data", payload)))
                    .retrieve()
                    .body(String.class);
        } catch (RestClientException e) {
            // Sin el mensaje: el cuerpo de Google puede llevar lo que se mandó.
            throw new IllegalStateException("Secret Manager no ha aceptado la versión nueva de " + secret
                    + ": " + e.getClass().getSimpleName());
        }
        try {
            JsonNode name = JSON.readTree(body == null ? "" : body).path("name");
            if (!name.isString() || name.asString().isBlank()) {
                throw new IllegalStateException("Secret Manager no ha devuelto el nombre de la versión de " + secret);
            }
            return name.asString();
        } catch (JacksonException e) {
            throw new IllegalStateException("Secret Manager ha contestado algo que no es JSON al añadir a " + secret);
        }
    }

    /** El formato que lee el script: claves fijas, valores entre comillas donde hace falta. */
    static String yaml(SignupRecord r) {
        return "# Alta por Embedded Signup del negocio " + r.business().value() + ", "
                + DateTimeFormatter.ISO_INSTANT.format(r.at().truncatedTo(ChronoUnit.SECONDS))
                + ". La lee infra/scripts/alta-negocio-prd.sh (paso 15). Lleva su token y su PIN: no se imprime.\n"
                + "negocio: " + r.business().value() + "\n"
                + "pais: " + r.country() + "\n"
                + "waba-id: \"" + r.wabaId() + "\"\n"
                + "phone-number-id: \"" + r.phoneNumberId() + "\"\n"
                + "registrado: " + r.registered() + "\n"
                + "codigo-error-registro: " + (r.registerErrorCode() == null ? "null" : r.registerErrorCode()) + "\n"
                + "coexistencia: " + r.onBusinessApp() + "\n"
                + "pin: \"" + (r.pin() == null ? "" : r.pin()) + "\"\n"
                + "access-token: \"" + r.token().value() + "\"\n";
    }
}
