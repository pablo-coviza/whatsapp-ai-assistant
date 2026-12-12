package com.pablocoviza.assistant.driven.whatsapp;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.pablocoviza.assistant.application.port.out.WhatsAppSendException;
import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.OutgoingMessage;
import com.pablocoviza.assistant.domain.model.TemplateMessage;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Envía texto, botones, listas y plantillas por la Cloud API: POST /{version}/{phone-number-id}/messages.
 * El token va por negocio (accessTokens, clave phone-number-id). WhatsApp
 * corta en 4.096 caracteres; se recorta antes por si acaso. Los interactivos ya
 * llegan dentro de los límites de Meta (OutgoingMessage los comprueba). Si Meta
 * devuelve error, se lanza WhatsAppSendException con su código y sin el cuerpo,
 * que puede llevar el teléfono.
 */
public class WhatsAppCloudApiSender implements WhatsAppSender {

    private static final int MAX_TEXT_LENGTH = 4096;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RestClient restClient;
    private final Map<String, String> accessTokens;

    /**
     * El cliente HTTP de producción: 5 s para conectar y 10 s para leer. Con java.net.http y no con
     * HttpURLConnection, que en un 401 con WWW-Authenticate no deja leer el cuerpo y se perdía el código de
     * Meta (190, token anulado; staging, 23/10/2026).
     */
    public static RestClient restClient(String baseUrl) {
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        requestFactory.setReadTimeout(Duration.ofSeconds(10));
        return RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory).build();
    }

    public WhatsAppCloudApiSender(RestClient restClient, Map<String, String> accessTokens) {
        this.restClient = restClient;
        this.accessTokens = Map.copyOf(accessTokens);
    }

    @Override
    public Optional<String> sendText(Business business, ContactId to, String text) {
        String body = text.length() > MAX_TEXT_LENGTH ? text.substring(0, MAX_TEXT_LENGTH) : text;
        return post(business, to, "text", Map.<String, Object>of("preview_url", false, "body", body));
    }

    @Override
    public Optional<String> sendInteractive(Business business, ContactId to, OutgoingMessage message) {
        return switch (message) {
            case OutgoingMessage.Text text -> sendText(business, to, text.body());
            case OutgoingMessage.Buttons buttons -> post(business, to, "interactive", Map.<String, Object>of(
                    "type", "button",
                    "body", Map.of("text", buttons.body()),
                    "action", Map.of("buttons", buttons.buttons().stream()
                            .map(b -> Map.of("type", "reply", "reply", Map.of("id", b.id(), "title", b.title())))
                            .toList())));
            case OutgoingMessage.ListMenu list -> post(business, to, "interactive", Map.<String, Object>of(
                    "type", "list",
                    "body", Map.of("text", list.body()),
                    "action", Map.of(
                            "button", list.button(),
                            "sections", List.of(Map.of(
                                    "title", list.section(),
                                    "rows", list.rows().stream().map(WhatsAppCloudApiSender::row).toList())))));
        };
    }

    /**
     * Una plantilla aprobada: el cuerpo con sus variables por orden y, por cada botón de respuesta rápida, el
     * payload que Meta devuelve al pulsarlo (components de tipo button, sub_type quick_reply, por índice).
     */
    @Override
    public Optional<String> sendTemplate(Business business, ContactId to, TemplateMessage template) {
        List<Map<String, Object>> components = new ArrayList<>();
        if (!template.bodyParams().isEmpty()) {
            components.add(Map.of("type", "body", "parameters", template.bodyParams().stream()
                    .map(text -> Map.of("type", "text", "text", text)).toList()));
        }
        for (int i = 0; i < template.quickReplyPayloads().size(); i++) {
            components.add(Map.of("type", "button", "sub_type", "quick_reply", "index", Integer.toString(i),
                    "parameters", List.of(Map.of("type", "payload", "payload", template.quickReplyPayloads().get(i)))));
        }
        return post(business, to, "template", Map.of(
                "name", template.name(),
                "language", Map.of("code", template.language()),
                "components", components));
    }

    private static Map<String, Object> row(OutgoingMessage.Row row) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", row.id());
        json.put("title", row.title());
        if (row.description() != null) {
            json.put("description", row.description());
        }
        return json;
    }

    private Optional<String> post(Business business, ContactId to, String type, Map<String, Object> content) {
        String token = accessTokens.get(business.phoneNumberId());
        if (token == null) {
            throw new IllegalStateException("Sin token de WhatsApp para el negocio " + business.id().value());
        }
        SendResponse response;
        try {
            response = restClient.post()
                    .uri("/{phoneNumberId}/messages", business.phoneNumberId())
                    .headers(headers -> headers.setBearerAuth(token))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "messaging_product", "whatsapp",
                            "recipient_type", "individual",
                            "to", to.phoneNumber(),
                            "type", type,
                            type, content))
                    .retrieve()
                    .body(SendResponse.class);
        } catch (RestClientResponseException e) {
            WhatsAppSendException.Kind kind = e.getStatusCode().is5xxServerError()
                    ? WhatsAppSendException.Kind.ERROR_SERVIDOR
                    : WhatsAppSendException.Kind.ERROR_CLIENTE;
            throw new WhatsAppSendException(kind, metaErrorCode(e.getResponseBodyAsString()), null);
        } catch (ResourceAccessException e) {
            throw new WhatsAppSendException(WhatsAppSendException.Kind.TIMEOUT, null, null);
        } catch (RestClientException e) {
            throw new WhatsAppSendException(WhatsAppSendException.Kind.ERROR, null, null);
        }
        if (response == null || response.messages() == null || response.messages().isEmpty()) {
            return Optional.empty();
        }
        return Optional.ofNullable(response.messages().getFirst().id());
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

    /** Solo lo que se usa de la respuesta de Meta; el resto (contacts, con el teléfono) se ignora. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record SendResponse(List<SentMessage> messages) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record SentMessage(String id) {
    }
}
