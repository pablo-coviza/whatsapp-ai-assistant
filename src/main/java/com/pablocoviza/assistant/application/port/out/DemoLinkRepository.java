package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.time.Instant;
import java.util.Optional;

/**
 * A qué demo está vinculado un contacto del negocio base (el de la demo pública, docs/demo-por-contacto.md): el
 * seudónimo del contacto en el negocio base, la demo y hasta cuándo. Nunca el teléfono. Los datos caducan solos.
 */
public interface DemoLinkRepository {

    /**
     * La demo vinculada a ese contacto si el vínculo sigue vigente en now (until posterior a now). Compara la hora
     * guardada, no la existencia del documento: la caducidad de los datos puede tardar un día en borrarlo.
     */
    Optional<String> demoOf(BusinessId base, ContactPseudonym contact, Instant now);

    /** Vincula al contacto con esa demo hasta until; sustituye el vínculo que hubiera (gana el último código). */
    void link(BusinessId base, ContactPseudonym contact, String demo, Instant until);
}
