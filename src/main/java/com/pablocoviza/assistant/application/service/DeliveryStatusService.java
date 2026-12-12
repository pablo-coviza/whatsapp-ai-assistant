package com.pablocoviza.assistant.application.service;

import com.pablocoviza.assistant.application.port.in.RecordDeliveryStatusUseCase;
import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.port.out.BusinessRepository;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.PriceCategory;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.PriceType;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.WhatsAppStatus;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.DeliveryStatus;

/**
 * Convierte cada aviso de estado en un evento whatsapp_estado: el wamid
 * saliente pasa a su referencia (la misma clave que ref_salida de
 * whatsapp_envio, para unir envío y estados) y el pricing se normaliza a las
 * listas cerradas del esquema.
 */
public class DeliveryStatusService implements RecordDeliveryStatusUseCase {

    private final BusinessRepository businesses;
    private final Pseudonymizer pseudonymizer;
    private final AttentionTelemetry telemetry;

    public DeliveryStatusService(BusinessRepository businesses, Pseudonymizer pseudonymizer, AttentionTelemetry telemetry) {
        this.businesses = businesses;
        this.pseudonymizer = pseudonymizer;
        this.telemetry = telemetry;
    }

    @Override
    public void record(DeliveryStatus status) {
        BusinessId business = businesses.findByPhoneNumberId(status.phoneNumberId()).map(Business::id).orElse(null);
        Integer errorCode = status.errorCode() != null && status.errorCode() >= 0 ? status.errorCode() : null;
        telemetry.record(new WhatsAppStatus(business, pseudonymizer.messageRef(status.outgoingWamid()), status.state(),
                status.timestamp(), errorCode, status.billable(), category(status.category()), priceType(status.priceType())));
    }

    private static PriceCategory category(String category) {
        if (category == null) {
            return null;
        }
        return switch (category) {
            case "service" -> PriceCategory.SERVICE;
            case "utility" -> PriceCategory.UTILITY;
            case "marketing" -> PriceCategory.MARKETING;
            case "authentication" -> PriceCategory.AUTHENTICATION;
            default -> PriceCategory.OTRO;
        };
    }

    private static PriceType priceType(String type) {
        if (type == null) {
            return null;
        }
        return switch (type) {
            case "regular" -> PriceType.REGULAR;
            case "free_customer_service" -> PriceType.FREE_CUSTOMER_SERVICE;
            case "free_entry_point" -> PriceType.FREE_ENTRY_POINT;
            default -> PriceType.OTRO;
        };
    }
}
