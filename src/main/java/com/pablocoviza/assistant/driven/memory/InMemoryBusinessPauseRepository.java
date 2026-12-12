package com.pablocoviza.assistant.driven.memory;

import com.pablocoviza.assistant.application.port.out.BusinessPauseRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryBusinessPauseRepository implements BusinessPauseRepository {

    private final Map<String, Instant> until = new ConcurrentHashMap<>();

    @Override
    public Optional<Instant> pausedUntil(BusinessId business) {
        return Optional.ofNullable(until.get(business.value()));
    }

    @Override
    public void pause(BusinessId business, Instant until) {
        this.until.put(business.value(), until.truncatedTo(ChronoUnit.SECONDS));
    }

    @Override
    public void resume(BusinessId business) {
        until.remove(business.value());
    }
}
