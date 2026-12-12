package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.OutgoingMessage;
import com.pablocoviza.assistant.domain.model.TemplateMessage;
import java.util.Optional;

public interface WhatsAppSender {

    /**
     * Envía un texto y devuelve el wamid saliente si Meta lo da. Si falla,
     * lanza WhatsAppSendException.
     */
    Optional<String> sendText(Business business, ContactId to, String text);

    /**
     * Envía botones o una lista (los menús de la cita), con el mismo contrato que sendText. Solo lo usan
     * los negocios con agenda: un emisor que no los sabe mandar falla.
     */
    default Optional<String> sendInteractive(Business business, ContactId to, OutgoingMessage message) {
        if (message instanceof OutgoingMessage.Text text) {
            return sendText(business, to, text.body());
        }
        throw new UnsupportedOperationException("Este emisor no manda mensajes interactivos");
    }

    /**
     * Envía una plantilla aprobada (el recordatorio con la ventana de 24 h cerrada), con el mismo contrato que
     * sendText. Un emisor que no las sabe mandar falla.
     */
    default Optional<String> sendTemplate(Business business, ContactId to, TemplateMessage template) {
        throw new UnsupportedOperationException("Este emisor no manda plantillas");
    }
}
