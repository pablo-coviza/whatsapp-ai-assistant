package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.time.Instant;
import java.util.Optional;

/**
 * Hasta cuándo el asistente no contesta a un contacto de un negocio, porque el
 * negocio le ha contestado a mano. Se guarda solo el seudónimo del contacto y
 * la hora: nunca teléfono, texto ni wamid. Los datos caducan solos.
 */
public interface ContactPauseRepository {

    /**
     * Pausa hasta until. Solo alarga: si ya había una pausa más larga se queda
     * esa, así un eco viejo reenviado por Meta no acorta nada. Con concurrencia
     * gana siempre la más larga.
     */
    void extendPause(BusinessId business, ContactPseudonym contact, Instant until);

    /**
     * El final de la pausa guardada, aunque ya haya pasado: quien llama la compara
     * con su reloj (la caducidad de los datos puede tardar en borrar el documento).
     */
    Optional<Instant> pausedUntil(BusinessId business, ContactPseudonym contact);

    /** Acaba la pausa ahora (el negocio ha contestado desde su panel): el asistente vuelve a atender al contacto. */
    void endPause(BusinessId business, ContactPseudonym contact);
}
