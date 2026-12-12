package com.pablocoviza.assistant.driven.memory;

import com.pablocoviza.assistant.application.port.out.DemoProfileRepository;
import com.pablocoviza.assistant.domain.model.DemoProfile;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Perfiles de demo en memoria: una sola instancia. Se pierden al reiniciar, como los contadores. */
public class InMemoryDemoProfileRepository implements DemoProfileRepository {

    private final Map<String, DemoProfile> profiles = new ConcurrentHashMap<>();

    @Override
    public Optional<DemoProfile> find(String id) {
        return Optional.ofNullable(profiles.get(id));
    }

    @Override
    public void save(DemoProfile profile) {
        profiles.put(profile.id(), profile);
    }

    /** Para los tests: borra el perfil, como hace el script de la demo. */
    public void delete(String id) {
        profiles.remove(id);
    }
}
