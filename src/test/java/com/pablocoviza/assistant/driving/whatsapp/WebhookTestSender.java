package com.pablocoviza.assistant.driving.whatsapp;

import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/** Emisor de pruebas: guarda el texto y devuelve un wamid saliente, como la Cloud API. */
final class WebhookTestSender {

    private static final AtomicReference<String> LAST = new AtomicReference<>();

    private WebhookTestSender() {
    }

    static WhatsAppSender into(List<String> sentMessages) {
        return (business, to, text) -> {
            sentMessages.add(text);
            String wamid = "wamid.SALIDA." + UUID.randomUUID();
            LAST.set(wamid);
            return Optional.of(wamid);
        };
    }

    static String lastOutgoingWamid() {
        return LAST.get();
    }
}
