package com.pablocoviza.assistant.driven.memory;

import com.pablocoviza.assistant.application.port.out.DemoLinkRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Vínculos de los contactos con su demo en memoria (a segundos, como Firestore): una sola instancia. Como en Firestore,
 * se compara la hora guardada con now: un vínculo vencido sigue en el mapa pero no se devuelve.
 */
public class InMemoryDemoLinkRepository implements DemoLinkRepository {

    private record Link(String demo, Instant until) {
    }

    private final Map<String, Link> links = new ConcurrentHashMap<>();

    @Override
    public Optional<String> demoOf(BusinessId base, ContactPseudonym contact, Instant now) {
        Link link = links.get(key(base, contact));
        return link != null && link.until().isAfter(now) ? Optional.of(link.demo()) : Optional.empty();
    }

    @Override
    public void link(BusinessId base, ContactPseudonym contact, String demo, Instant until) {
        links.put(key(base, contact), new Link(demo, until.truncatedTo(ChronoUnit.SECONDS)));
    }

    private static String key(BusinessId base, ContactPseudonym contact) {
        return base.value() + "_" + contact.value();
    }
}
