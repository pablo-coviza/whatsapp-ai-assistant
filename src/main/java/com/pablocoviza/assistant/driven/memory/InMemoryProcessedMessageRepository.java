package com.pablocoviza.assistant.driven.memory;

import com.pablocoviza.assistant.application.port.out.ProcessedMessageRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Recuerda cada wamid hasta su timestamp de Meta más retention, como hace el
 * TTL de Firestore. Una sola instancia.
 */
public class InMemoryProcessedMessageRepository implements ProcessedMessageRepository {

    private final Map<String, Instant> expiresAt = new ConcurrentHashMap<>();
    private final Duration retention;
    private final Clock clock;

    public InMemoryProcessedMessageRepository(Duration retention, Clock clock) {
        this.retention = retention;
        this.clock = clock;
    }

    @Override
    public boolean registerIfNew(String messageRef, Instant sentAt) {
        Instant now = clock.instant();
        expiresAt.values().removeIf(at -> !at.isAfter(now));
        return expiresAt.putIfAbsent(messageRef, sentAt.plus(retention)) == null;
    }

    @Override
    public boolean isRegistered(String messageRef) {
        Instant at = expiresAt.get(messageRef);
        return at != null && at.isAfter(clock.instant());
    }
}
