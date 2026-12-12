package com.pablocoviza.assistant.driven.memory;

import com.pablocoviza.assistant.application.port.out.ExcludedContactRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.ExcludedContact;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryExcludedContactRepository implements ExcludedContactRepository {

    private final Map<String, ExcludedContact> excluded = new ConcurrentHashMap<>();

    @Override
    public boolean isExcluded(BusinessId business, ContactPseudonym contact) {
        return excluded.containsKey(key(business, contact));
    }

    @Override
    public List<ExcludedContact> list(BusinessId business) {
        return excluded.entrySet().stream()
                .filter(e -> e.getKey().startsWith(business.value() + "_"))
                .map(Map.Entry::getValue)
                .sorted(Comparator.comparing(ExcludedContact::since).thenComparing(c -> c.contact().value()))
                .toList();
    }

    @Override
    public void exclude(BusinessId business, ExcludedContact contact) {
        excluded.put(key(business, contact.contact()), contact);
    }

    @Override
    public void readmit(BusinessId business, ContactPseudonym contact) {
        excluded.remove(key(business, contact));
    }

    private static String key(BusinessId business, ContactPseudonym contact) {
        return business.value() + "_" + contact.value();
    }
}
