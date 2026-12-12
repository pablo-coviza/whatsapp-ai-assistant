package com.pablocoviza.assistant.driven.memory;

import com.pablocoviza.assistant.application.port.out.ConsentRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.ReminderConsent;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryConsentRepository implements ConsentRepository {

    private final Map<String, ReminderConsent> consents = new ConcurrentHashMap<>();

    @Override
    public Optional<ReminderConsent> consent(BusinessId business, ContactPseudonym contact) {
        return Optional.ofNullable(consents.get(key(business, contact)));
    }

    @Override
    public void record(BusinessId business, ContactPseudonym contact, ReminderConsent consent) {
        consents.put(key(business, contact), consent);
    }

    private static String key(BusinessId business, ContactPseudonym contact) {
        return business.value() + "_" + contact.value();
    }
}
