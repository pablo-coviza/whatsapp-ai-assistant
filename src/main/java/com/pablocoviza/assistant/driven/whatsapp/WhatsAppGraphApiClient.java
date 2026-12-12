package com.pablocoviza.assistant.driven.whatsapp;

import com.pablocoviza.assistant.application.port.out.GraphApiException;
import com.pablocoviza.assistant.application.port.out.MetaGraphApi;
import com.pablocoviza.assistant.domain.model.BusinessToken;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * La Graph API de Meta para el alta de un negocio, con el cliente HTTP de producción (el mismo de
 * WhatsAppCloudApiSender). El App Secret solo viaja en el cuerpo del canje y en la cabecera Authorization del
 * debug_token (el token de app «id|secreto»), nunca en una URL; los tokens, en la cabecera. Las respuestas se leen
 * como JSON y solo se guarda lo que se usa; de un error, su código y nada más.
 */
public class WhatsAppGraphApiClient implements MetaGraphApi {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RestClient restClient;
    private final String appId;
    private final String appSecret;

    public WhatsAppGraphApiClient(RestClient restClient, String appId, String appSecret) {
        this.restClient = restClient;
        this.appId = appId;
        this.appSecret = appSecret;
    }

    @Override
    public BusinessToken exchangeCode(String code) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", appId);
        form.add("client_secret", appSecret);
        form.add("code", code);
        JsonNode response = call(() -> restClient.post()
                .uri("/oauth/access_token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(String.class));
        String token = response.path("access_token").asString("");
        if (token.isBlank()) {
            throw new GraphApiException(GraphApiException.Kind.RESPUESTA_INESPERADA, null);
        }
        return new BusinessToken(token);
    }

    @Override
    public TokenInfo debugToken(BusinessToken token) {
        JsonNode data = call(() -> restClient.get()
                .uri(builder -> builder.path("/debug_token").queryParam("input_token", token.value()).build())
                .headers(headers -> headers.setBearerAuth(appId + "|" + appSecret))
                .retrieve()
                .body(String.class)).path("data");
        if (data.isMissingNode() || !data.isObject()) {
            throw new GraphApiException(GraphApiException.Kind.RESPUESTA_INESPERADA, null);
        }
        Set<String> scopes = new HashSet<>();
        data.path("scopes").forEach(scope -> scopes.add(scope.asString()));
        Set<String> wabas = new HashSet<>();
        for (JsonNode granular : data.path("granular_scopes")) {
            String scope = granular.path("scope").asString("");
            if (scope.equals(TokenInfo.MESSAGING) || scope.equals(TokenInfo.MANAGEMENT)) {
                granular.path("target_ids").forEach(id -> wabas.add(id.asString()));
            }
        }
        JsonNode expires = data.path("expires_at");
        return new TokenInfo(data.path("is_valid").asBoolean(false), data.path("app_id").asString(null), scopes, wabas,
                expires.isNumber() ? expires.asLong() : null);
    }

    @Override
    public List<String> phoneNumbersOf(String wabaId, BusinessToken token) {
        JsonNode response = call(() -> restClient.get()
                .uri("/{waba}/phone_numbers?fields=id&limit=100", wabaId)
                .headers(headers -> headers.setBearerAuth(token.value()))
                .retrieve()
                .body(String.class));
        List<String> ids = new ArrayList<>();
        response.path("data").forEach(number -> {
            String id = number.path("id").asString("");
            if (!id.isBlank()) {
                ids.add(id);
            }
        });
        return List.copyOf(ids);
    }

    @Override
    public PhoneNumberInfo phoneNumber(String phoneNumberId, BusinessToken token) {
        JsonNode response = call(() -> restClient.get()
                .uri("/{number}?fields=is_on_biz_app,platform_type", phoneNumberId)
                .headers(headers -> headers.setBearerAuth(token.value()))
                .retrieve()
                .body(String.class));
        JsonNode platform = response.path("platform_type");
        return new PhoneNumberInfo(response.path("is_on_biz_app").asBoolean(false),
                platform.isString() ? platform.asString() : null);
    }

    @Override
    public boolean isAppSubscribed(String wabaId, BusinessToken token) {
        JsonNode response = call(() -> restClient.get()
                .uri("/{waba}/subscribed_apps", wabaId)
                .headers(headers -> headers.setBearerAuth(token.value()))
                .retrieve()
                .body(String.class));
        for (JsonNode app : response.path("data")) {
            if (appId.equals(app.path("whatsapp_business_api_data").path("id").asString(""))) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void subscribeApp(String wabaId, BusinessToken token) {
        JsonNode response = call(() -> restClient.post()
                .uri("/{waba}/subscribed_apps", wabaId)
                .headers(headers -> headers.setBearerAuth(token.value()))
                .retrieve()
                .body(String.class));
        requireSuccess(response);
    }

    @Override
    public void registerNumber(String phoneNumberId, String pin, BusinessToken token) {
        JsonNode response = call(() -> restClient.post()
                .uri("/{phoneNumberId}/register", phoneNumberId)
                .headers(headers -> headers.setBearerAuth(token.value()))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("messaging_product", "whatsapp", "pin", pin))
                .retrieve()
                .body(String.class));
        requireSuccess(response);
    }

    private static void requireSuccess(JsonNode response) {
        if (!response.path("success").asBoolean(false)) {
            throw new GraphApiException(GraphApiException.Kind.RESPUESTA_INESPERADA, null);
        }
    }

    /** Una llamada a Meta: su JSON, o una GraphApiException clasificada y sin el cuerpo. */
    private static JsonNode call(Supplier<String> request) {
        String body;
        try {
            body = request.get();
        } catch (RestClientResponseException e) {
            GraphApiException.Kind kind = e.getStatusCode().is5xxServerError()
                    ? GraphApiException.Kind.ERROR_SERVIDOR
                    : GraphApiException.Kind.ERROR_CLIENTE;
            throw new GraphApiException(kind, metaErrorCode(e.getResponseBodyAsString()));
        } catch (ResourceAccessException e) {
            throw new GraphApiException(GraphApiException.Kind.TIMEOUT, null);
        } catch (RestClientException e) {
            throw new GraphApiException(GraphApiException.Kind.ERROR, null);
        }
        try {
            JsonNode json = JSON.readTree(body == null ? "" : body);
            if (json == null || json.isMissingNode() || !json.isObject()) {
                throw new GraphApiException(GraphApiException.Kind.RESPUESTA_INESPERADA, null);
            }
            return json;
        } catch (JacksonException e) {
            throw new GraphApiException(GraphApiException.Kind.RESPUESTA_INESPERADA, null);
        }
    }

    /** error.code del cuerpo de Meta, o null si no se puede leer. */
    private static Integer metaErrorCode(String errorBody) {
        try {
            JsonNode code = JSON.readTree(errorBody).path("error").path("code");
            return code.isInt() ? code.asInt() : null;
        } catch (JacksonException e) {
            return null;
        }
    }
}
