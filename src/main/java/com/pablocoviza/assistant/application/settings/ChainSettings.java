package com.pablocoviza.assistant.application.settings;

import java.time.Duration;
import java.util.Objects;

/**
 * retriesFirstProvider: reintentos del modelo principal antes de pasar al siguiente.
 * failuresToOpen: fallos seguidos que abren el circuito de un proveedor.
 * openDuration: tiempo que un proveedor con el circuito abierto se salta.
 * requestTimeout: lo que espera cada llamada a un proveedor (assistant.chain.request-timeout); la cadena no empieza
 * un intento que no cabría en el plazo total que le dan (AiProviderChain.generate con plazo).
 */
public record ChainSettings(int retriesFirstProvider, int failuresToOpen, Duration openDuration, Duration requestTimeout) {

    /** El plazo por llamada de application.yml. */
    public static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(8);

    public ChainSettings {
        Objects.requireNonNull(openDuration, "openDuration");
        Objects.requireNonNull(requestTimeout, "requestTimeout");
        if (retriesFirstProvider < 0 || failuresToOpen <= 0 || openDuration.isNegative() || openDuration.isZero()
                || requestTimeout.isNegative() || requestTimeout.isZero()) {
            throw new IllegalArgumentException("Ajustes de la cadena no válidos");
        }
    }

    public ChainSettings(int retriesFirstProvider, int failuresToOpen, Duration openDuration) {
        this(retriesFirstProvider, failuresToOpen, openDuration, DEFAULT_REQUEST_TIMEOUT);
    }
}
