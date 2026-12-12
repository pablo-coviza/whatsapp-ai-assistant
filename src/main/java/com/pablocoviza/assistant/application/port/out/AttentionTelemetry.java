package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.application.telemetry.TelemetryEvent;

/**
 * Salida de los eventos v1. Nunca debe tumbar la atención: la implementación
 * se traga sus propios fallos.
 */
public interface AttentionTelemetry {

    void record(TelemetryEvent event);
}
