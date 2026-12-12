package com.pablocoviza.assistant.driven.email;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Envía un correo con Scaleway Transactional Email (región fr-par):
 * POST {base}/emails con la clave en X-Auth-Token. La misma petición que se
 * probó a mano el 16/10/2026 (SPF, DKIM y DMARC en PASS). Si falla, lanza
 * EmailSendException con el código HTTP y sin el cuerpo, que repite el
 * destinatario. Si lo acepta, devuelve un recibo con el principio del id y el
 * estado que contesta Scaleway, lo único de la respuesta que puede ir al log.
 */
public class ScalewayEmailClient {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RestClient restClient;
    private final String secretKey;
    private final String projectId;
    private final String fromAddress;

    public ScalewayEmailClient(RestClient restClient, String secretKey, String projectId, String fromAddress) {
        this.restClient = restClient;
        this.secretKey = secretKey;
        this.projectId = projectId;
        this.fromAddress = fromAddress;
    }

    /** Un correo con texto y HTML: los dos ayudan a no caer en spam. */
    public record Email(String to, String fromName, String subject, String text, String html) {
    }

    /**
     * Lo que contesta Scaleway al aceptar el correo, para el log: el principio de su id (8 caracteres hexadecimales:
     * con el id entero podrían salir 9 dígitos seguidos, que es lo que busca la revisión de teléfonos) y su estado
     * (new, sending, sent...). «-» si la respuesta no los trae. Con la hora y esto se encuentra el correo en Scaleway.
     */
    public record Receipt(String id, String status) {

        static final Receipt UNKNOWN = new Receipt("-", "-");
        private static final int ID_LENGTH = 8;
        private static final int STATUS_LENGTH = 20;

        /** De emails[0] de la respuesta. Un 200 que no se entiende sigue siendo un correo aceptado: recibo sin datos. */
        static Receipt from(String responseBody) {
            if (responseBody == null || responseBody.isBlank()) {
                return UNKNOWN;
            }
            try {
                JsonNode first = JSON.readTree(responseBody).path("emails").path(0);
                return new Receipt(only(first.path("id"), ID_LENGTH, true), only(first.path("status"), STATUS_LENGTH, false));
            } catch (JacksonException e) {
                return UNKNOWN;
            }
        }

        /** Solo hexadecimal (el id) o solo [a-z_] (el estado), y recortado: nada más de la respuesta llega al log. */
        private static String only(JsonNode node, int max, boolean hex) {
            if (!node.isString()) {
                return "-";
            }
            String value = node.asString().toLowerCase(Locale.ROOT);
            StringBuilder kept = new StringBuilder();
            for (int i = 0; i < value.length() && kept.length() < max; i++) {
                char c = value.charAt(i);
                boolean ok = hex ? (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') : (c >= 'a' && c <= 'z') || c == '_';
                if (ok) {
                    kept.append(c);
                }
            }
            return kept.isEmpty() ? "-" : kept.toString();
        }
    }

    public Receipt send(Email email) {
        try {
            String response = restClient.post()
                    .uri("/emails")
                    .header("X-Auth-Token", secretKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "project_id", projectId,
                            "from", Map.of("email", fromAddress, "name", email.fromName()),
                            "to", List.of(Map.of("email", email.to())),
                            "subject", email.subject(),
                            "text", email.text(),
                            "html", email.html()))
                    .retrieve()
                    .body(String.class);
            return Receipt.from(response);
        } catch (RestClientResponseException e) {
            throw new EmailSendException("Scaleway respondió " + e.getStatusCode().value());
        } catch (ResourceAccessException e) {
            throw new EmailSendException("Sin respuesta de Scaleway a tiempo");
        } catch (RestClientException e) {
            throw new EmailSendException("Error al llamar a Scaleway");
        }
    }

    /** Sin causa: la de RestClient puede llevar el cuerpo de la respuesta. */
    public static class EmailSendException extends RuntimeException {

        public EmailSendException(String message) {
            super(message);
        }
    }
}
