package com.pablocoviza.assistant.driving.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.domain.model.DeliveryStatus;
import com.pablocoviza.assistant.driving.whatsapp.dto.WebhookPayload;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class DeliveryStatusFromWebhookMapperTest {

    private final DeliveryStatusFromWebhookMapper mapper = new DeliveryStatusFromWebhookMapper();

    @Test
    void leeEstadoHoraPricingYCodigoDeError() {
        List<DeliveryStatus> statuses = mapper.deliveryStatusesFrom(payload("""
                {"id": "wamid.1", "status": "delivered", "timestamp": "1792164538", "recipient_id": "34600000001",
                 "pricing": {"billable": false, "pricing_model": "PMP", "category": "SERVICE", "type": "free_customer_service"}},
                {"id": "wamid.2", "status": "failed", "timestamp": "1792164539", "recipient_id": "34600000001",
                 "errors": [{"code": 131047, "title": "Re-engagement message", "message": "34600000001"}]}
                """));

        assertThat(statuses).containsExactly(
                new DeliveryStatus("1234567890", "wamid.1", DeliveryStatus.State.DELIVERED,
                        Instant.ofEpochSecond(1792164538), null, false, "service", "free_customer_service"),
                new DeliveryStatus("1234567890", "wamid.2", DeliveryStatus.State.FAILED,
                        Instant.ofEpochSecond(1792164539), 131047, null, null, null));
    }

    @Test
    void descartaEstadosDesconocidosOSinIdYAceptaHoraIlegible() {
        List<DeliveryStatus> statuses = mapper.deliveryStatusesFrom(payload("""
                {"id": "wamid.1", "status": "deleted", "timestamp": "1792164538"},
                {"status": "read", "timestamp": "1792164538"},
                {"id": "wamid.3", "status": "read", "timestamp": "ayer"}
                """));

        assertThat(statuses).singleElement()
                .satisfies(s -> {
                    assertThat(s.state()).isEqualTo(DeliveryStatus.State.READ);
                    assertThat(s.timestamp()).isNull();
                });
    }

    @Test
    void unWebhookSoloConMensajesNoTraeEstados() {
        assertThat(mapper.deliveryStatusesFrom(new WebhookPayload("whatsapp_business_account", List.of()))).isEmpty();
        assertThat(mapper.deliveryStatusesFrom(null)).isEmpty();
    }

    private static WebhookPayload payload(String statuses) {
        String json = """
                {"object": "whatsapp_business_account", "entry": [{"id": "1", "changes": [{"field": "messages",
                  "value": {"metadata": {"phone_number_id": "1234567890"}, "statuses": [%s]}}]}]}
                """.formatted(statuses);
        return JsonMapper.builder().build().readValue(json, WebhookPayload.class);
    }
}
