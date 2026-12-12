package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.model.DemoProfile;
import java.util.Optional;

/**
 * Los perfiles de demo (docs/demo-por-contacto.md): la ficha de un negocio interesado, en YAML, con versión y con la hora
 * de su subida. La app solo los lee; los escribe el script de la demo (por REST) y los tests, con save. El almacén no los
 * borra solo: se borran con el script o a mano, y la app deja de usar los que llevan más de assistant.demo.profile-ttl
 * subidos (DemoProfiles).
 */
public interface DemoProfileRepository {

    /** El perfil con ese id, o vacío si no existe. */
    Optional<DemoProfile> find(String id);

    /** Crea el perfil o lo sustituye entero. */
    void save(DemoProfile profile);
}
