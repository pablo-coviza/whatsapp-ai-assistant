package com.pablocoviza.assistant.driving.whatsapp;

import com.pablocoviza.assistant.application.service.SafeErrors;
import com.pablocoviza.assistant.domain.model.DeliveryStatus;
import com.pablocoviza.assistant.driving.whatsapp.dto.WebhookPayload;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Saca los avisos de estado (sent, delivered, read, failed) de un webhook.
 * Un estado que no está en esa lista, o con datos raros, se descarta sin
 * tumbar el resto del lote. Nunca lee recipient_id, que es el teléfono.
 */
public class DeliveryStatusFromWebhookMapper {

    private static final Logger log = LoggerFactory.getLogger(DeliveryStatusFromWebhookMapper.class);

    public List<DeliveryStatus> deliveryStatusesFrom(WebhookPayload payload) {
        List<DeliveryStatus> result = new ArrayList<>();
        if (payload == null || payload.entry() == null) {
            return result;
        }
        for (WebhookPayload.Entry entry : payload.entry()) {
            if (entry.changes() == null) {
                continue;
            }
            for (WebhookPayload.Change change : entry.changes()) {
                WebhookPayload.Value value = change.value();
                if (!"messages".equals(change.field()) || value == null || value.statuses() == null
                        || value.metadata() == null || value.metadata().phoneNumberId() == null) {
                    continue;
                }
                for (WebhookPayload.Status status : value.statuses()) {
                    deliveryStatusFrom(value.metadata().phoneNumberId(), status).ifPresent(result::add);
                }
            }
        }
        return result;
    }

    private Optional<DeliveryStatus> deliveryStatusFrom(String phoneNumberId, WebhookPayload.Status status) {
        if (status == null || status.id() == null || status.status() == null) {
            return Optional.empty();
        }
        DeliveryStatus.State state = switch (status.status()) {
            case "sent" -> DeliveryStatus.State.SENT;
            case "delivered" -> DeliveryStatus.State.DELIVERED;
            case "read" -> DeliveryStatus.State.READ;
            case "failed" -> DeliveryStatus.State.FAILED;
            default -> null;
        };
        if (state == null) {
            return Optional.empty();
        }
        try {
            WebhookPayload.Pricing pricing = status.pricing();
            return Optional.of(new DeliveryStatus(phoneNumberId, status.id(), state, timestamp(status.timestamp()),
                    firstErrorCode(status.errors()),
                    pricing == null ? null : pricing.billable(),
                    pricing == null ? null : lower(pricing.category()),
                    pricing == null ? null : lower(pricing.type())));
        } catch (RuntimeException e) {
            log.warn("Aviso de estado descartado por datos no válidos: {}", SafeErrors.describe(e));
            return Optional.empty();
        }
    }

    private static Integer firstErrorCode(List<WebhookPayload.StatusError> errors) {
        return errors == null || errors.isEmpty() || errors.getFirst() == null ? null : errors.getFirst().code();
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }

    private static Instant timestamp(String epochSeconds) {
        try {
            return Instant.ofEpochSecond(Long.parseLong(epochSeconds));
        } catch (RuntimeException e) {
            return null;
        }
    }
}
