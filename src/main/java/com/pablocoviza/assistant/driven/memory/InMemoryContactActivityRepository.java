package com.pablocoviza.assistant.driven.memory;

import com.pablocoviza.assistant.application.port.out.ContactActivityRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryContactActivityRepository implements ContactActivityRepository {

    private final Map<String, Instant> last = new ConcurrentHashMap<>();

    @Override
    public void touch(BusinessId business, ContactPseudonym contact, Instant at) {
        last.merge(key(business, contact), at, (current, candidate) -> candidate.isAfter(current) ? candidate : current);
    }

    @Override
    public Optional<Instant> lastInboundAt(BusinessId business, ContactPseudonym contact) {
        return Optional.ofNullable(last.get(key(business, contact)));
    }

    private static String key(BusinessId business, ContactPseudonym contact) {
        return business.value() + "_" + contact.value();
    }
}
