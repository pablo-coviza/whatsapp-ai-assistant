package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.model.AiRequest;
import com.pablocoviza.assistant.domain.model.AiResponse;
import java.time.Duration;

/** Un modelo de IA concreto. Cualquier fallo se lanza como AiProviderException. */
public interface AiProvider {

    String name();

    /** Modelo configurado, para la telemetría. */
    String model();

    /** Esfuerzo pedido (low, medium...) o null si el proveedor no lo admite. */
    default String effort() {
        return null;
    }

    /** Modo de razonamiento pedido (desactivado o adaptativo) o null si el proveedor no lo admite. */
    default String reasoning() {
        return null;
    }

    AiResponse generate(AiRequest request);

    /**
     * Como generate, pero esperando la respuesta como mucho timeout, para quien tiene un plazo total que cumplir (el
     * chat de la web: AiProviderChain.generateUntil). Quien llama no pide más que el plazo propio del proveedor. Por
     * defecto, el plazo propio: un proveedor que no sepa acortarlo sigue acotado por el suyo.
     */
    default AiResponse generate(AiRequest request, Duration timeout) {
        return generate(request);
    }
}
