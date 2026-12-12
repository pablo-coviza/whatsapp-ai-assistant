package com.pablocoviza.assistant.driven.memory;

import com.pablocoviza.assistant.application.port.out.ContactPauseRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Pausas en memoria (a segundos, como Firestore): una sola instancia. Se pierden al reiniciar, como los contadores. */
public class InMemoryContactPauseRepository implements ContactPauseRepository {

    private final Map<String, Instant> until = new ConcurrentHashMap<>();

    @Override
    public void extendPause(BusinessId business, ContactPseudonym contact, Instant until) {
        this.until.merge(key(business, contact), until.truncatedTo(ChronoUnit.SECONDS), (old, added) -> old.isAfter(added) ? old : added);
    }

    @Override
    public Optional<Instant> pausedUntil(BusinessId business, ContactPseudonym contact) {
        return Optional.ofNullable(until.get(key(business, contact)));
    }

    @Override
    public void endPause(BusinessId business, ContactPseudonym contact) {
        until.remove(key(business, contact));
    }

    private static String key(BusinessId business, ContactPseudonym contact) {
        return business.value() + "_" + contact.value();
    }
}
