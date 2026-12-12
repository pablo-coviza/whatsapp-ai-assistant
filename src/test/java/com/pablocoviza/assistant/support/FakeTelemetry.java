package com.pablocoviza.assistant.support;

import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Telemetría de pruebas: guarda los eventos en orden. */
public class FakeTelemetry implements AttentionTelemetry {

    private final List<TelemetryEvent> events = new CopyOnWriteArrayList<>();

    @Override
    public void record(TelemetryEvent event) {
        events.add(event);
    }

    public List<TelemetryEvent> events() {
        return List.copyOf(events);
    }

    public <T extends TelemetryEvent> List<T> of(Class<T> type) {
        return events.stream().filter(type::isInstance).map(type::cast).toList();
    }

    public void clear() {
        events.clear();
    }
}
