package com.pablocoviza.assistant.driven.memory;

import com.pablocoviza.assistant.application.port.out.VoiceSwitchRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Los interruptores de voz en memoria: para una sola instancia, desarrollo y tests. Arranca con los negocios que se le
 * pasen encendidos (assistant.voice.businesses); los demás, apagados.
 */
public class InMemoryVoiceSwitchRepository implements VoiceSwitchRepository {

    private final Map<String, Boolean> switches = new ConcurrentHashMap<>();

    public InMemoryVoiceSwitchRepository() {
    }

    public InMemoryVoiceSwitchRepository(Collection<String> enabled) {
        enabled.forEach(business -> switches.put(business, true));
    }

    @Override
    public Optional<Boolean> voiceEnabled(BusinessId business) {
        return Optional.ofNullable(switches.get(business.value()));
    }

    public void set(BusinessId business, boolean enabled) {
        switches.put(business.value(), enabled);
    }

    public void remove(BusinessId business) {
        switches.remove(business.value());
    }
}
