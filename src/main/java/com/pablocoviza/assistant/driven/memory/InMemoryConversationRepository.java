package com.pablocoviza.assistant.driven.memory;

import com.pablocoviza.assistant.application.port.out.ConversationRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.ConversationTurn;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** La memoria de 24 h en memoria (una instancia, sin cifrar): se pierde al reiniciar, como los contadores. */
public class InMemoryConversationRepository implements ConversationRepository {

    private record Stored(List<ConversationTurn> turns, Instant expireAt) {
    }

    private final Map<String, Stored> conversations = new ConcurrentHashMap<>();
    private final Clock clock;

    public InMemoryConversationRepository(Clock clock) {
        this.clock = clock;
    }

    @Override
    public List<ConversationTurn> recent(BusinessId business, ContactPseudonym contact, Instant since) {
        Stored stored = conversations.get(key(business, contact));
        if (stored == null || !stored.expireAt.isAfter(clock.instant())) {
            return List.of();
        }
        return stored.turns.stream().filter(t -> !t.at().isBefore(since)).toList();
    }

    @Override
    public void append(BusinessId business, ContactPseudonym contact, List<ConversationTurn> turns, int keepLast,
            Instant forgetBefore, Instant expireAt) {
        conversations.compute(key(business, contact), (k, stored) -> {
            List<ConversationTurn> all = new ArrayList<>();
            if (stored != null && stored.expireAt.isAfter(clock.instant())) {
                all.addAll(stored.turns);
            }
            all.addAll(turns);
            all.removeIf(turn -> turn.at().isBefore(forgetBefore));
            return new Stored(List.copyOf(all.subList(Math.max(0, all.size() - keepLast), all.size())), expireAt);
        });
    }

    private static String key(BusinessId business, ContactPseudonym contact) {
        return business.value() + "_" + contact.value();
    }
}
