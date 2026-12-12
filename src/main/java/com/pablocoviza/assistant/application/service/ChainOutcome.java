package com.pablocoviza.assistant.application.service;

import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.AttemptResult;
import com.pablocoviza.assistant.domain.model.AiResponse;
import java.util.List;
import java.util.Optional;

/**
 * Lo que ha pasado en la cadena: la respuesta (vacía si han fallado todos) y
 * cada intento, también los que se saltaron por circuito abierto.
 */
public record ChainOutcome(Optional<AiResponse> response, List<Attempt> attempts) {

    public ChainOutcome {
        attempts = List.copyOf(attempts);
    }

    /** Eslabón (desde 1) del intento que contestó, o null. */
    public Integer answeringLink() {
        return response.isEmpty() ? null : attempts.getLast().link();
    }

    /** Un intento: proveedor, posición, resultado, duración y respuesta si la hubo. */
    public record Attempt(
            String provider, String model, String effort, String reasoning, int link, int attempt,
            AttemptResult result, long latencyMs, AiResponse response) {
    }
}
