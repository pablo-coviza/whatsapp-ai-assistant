package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.PriceCategory;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.PriceType;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.WhatsAppStatus;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.DeliveryStatus;
import com.pablocoviza.assistant.driven.memory.ConfiguredBusinessRepository;
import com.pablocoviza.assistant.support.FakeTelemetry;
import com.pablocoviza.assistant.support.TestPrivacyKeys;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class DeliveryStatusServiceTest {

    private static final Business BUSINESS = new Business(new BusinessId("estudio-nora"), "Estudio Nora", "1234567890",
            "instrucciones", "fallback");

    private final FakeTelemetry telemetry = new FakeTelemetry();
    private final Pseudonymizer pseudonymizer = TestPrivacyKeys.pseudonymizer(BUSINESS.id());
    private final DeliveryStatusService service = new DeliveryStatusService(
            new ConfiguredBusinessRepository(List.of(BUSINESS)), pseudonymizer, telemetry);

    @Test
    void registraElEstadoConLaReferenciaDelWamidYElPricingNormalizado() {
        Instant at = Instant.parse("2026-10-16T15:28:58Z");

        service.record(new DeliveryStatus("1234567890", "wamid.salida", DeliveryStatus.State.DELIVERED, at, null,
                false, "service", "free_customer_service"));

        assertThat(telemetry.of(WhatsAppStatus.class)).containsExactly(new WhatsAppStatus(BUSINESS.id(),
                pseudonymizer.messageRef("wamid.salida"), DeliveryStatus.State.DELIVERED, at, null, false,
                PriceCategory.SERVICE, PriceType.FREE_CUSTOMER_SERVICE));
    }

    @Test
    void loQueNoConoceVaAOtroYUnNumeroNoRegistradoSinNegocio() {
        service.record(new DeliveryStatus("999", "wamid.salida", DeliveryStatus.State.FAILED, null, 131047,
                true, "marketing_lite", "nuevo_tipo"));

        assertThat(telemetry.of(WhatsAppStatus.class)).singleElement().satisfies(e -> {
            assertThat(e.business()).isNull();
            assertThat(e.metaErrorCode()).isEqualTo(131047);
            assertThat(e.category()).isEqualTo(PriceCategory.OTRO);
            assertThat(e.priceType()).isEqualTo(PriceType.OTRO);
        });
    }
}
