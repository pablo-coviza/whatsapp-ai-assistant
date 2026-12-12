package com.pablocoviza.assistant.driving.whatsapp;

import com.pablocoviza.assistant.application.service.SafeErrors;
import com.pablocoviza.assistant.domain.model.BusinessEcho;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.driving.whatsapp.dto.WebhookPayload;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Saca los ecos del negocio de un webhook: solo del campo smb_message_echoes, nunca de messages. Los
 * demás campos de coexistencia (history, smb_app_state_sync) no pausan nada: el historial son mensajes
 * viejos y la sincronización de estado no es una respuesta. Un eco con datos raros se descarta sin tumbar
 * el resto del lote. Nunca lee el texto ni el contenido del eco.
 */
public class BusinessEchoFromWebhookMapper {

    static final String FIELD = "smb_message_echoes";

    private static final Logger log = LoggerFactory.getLogger(BusinessEchoFromWebhookMapper.class);

    public List<BusinessEcho> businessEchoesFrom(WebhookPayload payload) {
        List<BusinessEcho> result = new ArrayList<>();
        if (payload == null || payload.entry() == null) {
            return result;
        }
        for (WebhookPayload.Entry entry : payload.entry()) {
            if (entry == null || entry.changes() == null) {
                continue;
            }
            for (WebhookPayload.Change change : entry.changes()) {
                WebhookPayload.Value value = change.value();
                if (!FIELD.equals(change.field()) || value == null || value.messageEchoes() == null
                        || value.metadata() == null || value.metadata().phoneNumberId() == null) {
                    continue;
                }
                for (WebhookPayload.Echo echo : value.messageEchoes()) {
                    echoFrom(value.metadata().phoneNumberId(), echo).ifPresent(result::add);
                }
            }
        }
        return result;
    }

    private Optional<BusinessEcho> echoFrom(String phoneNumberId, WebhookPayload.Echo echo) {
        if (echo == null || echo.id() == null || echo.to() == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(new BusinessEcho(echo.id(), phoneNumberId, new ContactId(digitsOf(echo.to())), sentAt(echo)));
        } catch (RuntimeException e) {
            log.warn("Eco del webhook descartado por datos no válidos: {}", SafeErrors.describe(e));
            return Optional.empty();
        }
    }

    /** Meta documenta el teléfono con "+" en la tabla y sin él en el ejemplo; el cliente entrante llega sin él. */
    private static String digitsOf(String phone) {
        return phone.startsWith("+") ? phone.substring(1) : phone;
    }

    private static Instant sentAt(WebhookPayload.Echo echo) {
        try {
            return Instant.ofEpochSecond(Long.parseLong(echo.timestamp()));
        } catch (RuntimeException e) {
            return null;
        }
    }
}
