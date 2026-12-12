package com.pablocoviza.assistant.driven.memory;

import com.pablocoviza.assistant.application.port.out.BusinessRepository;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.Locale;

/** Negocios cargados desde la configuración al arrancar. */
public class ConfiguredBusinessRepository implements BusinessRepository {

    private final Map<String, Business> byPhoneNumberId;
    private final Map<BusinessId, Business> byId;
    private final Map<String, List<Business>> byWabaId;
    private final List<Business> all;

    public ConfiguredBusinessRepository(List<Business> businesses) {
        this.byPhoneNumberId = businesses.stream()
                .collect(Collectors.toUnmodifiableMap(Business::phoneNumberId, Function.identity()));
        this.byId = businesses.stream().collect(Collectors.toUnmodifiableMap(Business::id, Function.identity()));
        this.byWabaId = businesses.stream().filter(b -> b.wabaId() != null)
                .collect(Collectors.groupingBy(Business::wabaId, Collectors.toUnmodifiableList()));
        this.all = List.copyOf(businesses);
    }

    @Override
    public Optional<Business> findByOwnerEmail(String email) {
        if (email == null || email.isBlank()) {
            return Optional.empty();
        }
        String wanted = email.strip().toLowerCase(Locale.ROOT);
        return all.stream().filter(b -> b.ownerEmail() != null && b.ownerEmail().toLowerCase(Locale.ROOT).equals(wanted)).findFirst();
    }

    @Override
    public Optional<Business> findByPhoneNumberId(String phoneNumberId) {
        return Optional.ofNullable(byPhoneNumberId.get(phoneNumberId));
    }

    @Override
    public Optional<Business> findById(BusinessId id) {
        return Optional.ofNullable(byId.get(id));
    }

    @Override
    public List<Business> findByWabaId(String wabaId) {
        return wabaId == null ? List.of() : byWabaId.getOrDefault(wabaId, List.of());
    }
}
