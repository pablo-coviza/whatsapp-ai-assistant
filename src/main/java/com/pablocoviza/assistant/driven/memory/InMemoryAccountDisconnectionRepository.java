package com.pablocoviza.assistant.driven.memory;

import com.pablocoviza.assistant.application.port.out.AccountDisconnectionRepository;
import com.pablocoviza.assistant.domain.model.AccountDisconnection;
import com.pablocoviza.assistant.domain.model.BusinessId;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Gemelo en memoria de FirestoreAccountDisconnectionRepository: sin caducidad, y con la hora al segundo como allí. */
public class InMemoryAccountDisconnectionRepository implements AccountDisconnectionRepository {

    /** La desconexión (nula si está conectado) y la hora del último aviso procesado. */
    private record State(AccountDisconnection disconnection, Instant lastEventAt) {
    }

    private final Map<String, State> states = new ConcurrentHashMap<>();

    @Override
    public Optional<AccountDisconnection> find(BusinessId business) {
        State state = states.get(business.value());
        return state == null ? Optional.empty() : Optional.ofNullable(state.disconnection());
    }

    @Override
    public boolean record(BusinessId business, AccountDisconnection disconnection) {
        Instant at = disconnection.at().truncatedTo(ChronoUnit.SECONDS);
        AccountDisconnection stored = new AccountDisconnection(disconnection.kind(), disconnection.reason(),
                disconnection.initiatedBy(), at);
        return apply(business, at, stored);
    }

    @Override
    public boolean reconnect(BusinessId business, Instant at) {
        return apply(business, at.truncatedTo(ChronoUnit.SECONDS), null);
    }

    @Override
    public void clear(BusinessId business) {
        states.remove(business.value());
    }

    private boolean apply(BusinessId business, Instant at, AccountDisconnection disconnection) {
        boolean[] applied = {false};
        states.compute(business.value(), (key, current) -> {
            if (current != null && current.lastEventAt() != null && at.isBefore(current.lastEventAt())) {
                return current;
            }
            applied[0] = true;
            return new State(disconnection, at);
        });
        return applied[0];
    }
}
