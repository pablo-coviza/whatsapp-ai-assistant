package com.pablocoviza.assistant.driven.firestore;

import com.google.api.gax.retrying.RetrySettings;
import com.google.cloud.firestore.FirestoreOptions;
import java.time.Duration;

/**
 * Plazos de Firestore (revisión del 29/10/2026, resiliencia): sin ellos, los «refuerzos» que degradan al lanzar
 * excepción no degradan si Firestore se cuelga, y una atención se queda esperando. Cada llamada espera 3 s (hasta 5 s
 * en los reintentos) y, con reintentos, 8 s en total: cabe en lo que espera un cliente y en los 10 s de Cloud Run del
 * chat de la web. Las transacciones (contadores) reintentan por su cuenta (TransactionOptions), cada vez con este
 * plazo.
 */
public final class FirestoreTimeouts {

    static final Duration RPC_TIMEOUT = Duration.ofSeconds(3);
    static final Duration MAX_RPC_TIMEOUT = Duration.ofSeconds(5);
    static final Duration TOTAL_TIMEOUT = Duration.ofSeconds(8);

    private FirestoreTimeouts() {
    }

    public static FirestoreOptions.Builder apply(FirestoreOptions.Builder builder) {
        return builder.setRetrySettings(RetrySettings.newBuilder()
                .setInitialRpcTimeoutDuration(RPC_TIMEOUT)
                .setRpcTimeoutMultiplier(1.5)
                .setMaxRpcTimeoutDuration(MAX_RPC_TIMEOUT)
                .setTotalTimeoutDuration(TOTAL_TIMEOUT)
                .setInitialRetryDelayDuration(Duration.ofMillis(100))
                .setRetryDelayMultiplier(2.0)
                .setMaxRetryDelayDuration(Duration.ofSeconds(1))
                .setMaxAttempts(3)
                .build());
    }
}
