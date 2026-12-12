package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.model.BusinessId;
import java.time.Instant;
import java.util.Optional;

/**
 * El asistente callado para todo un negocio, desde su panel («callado hasta…», «de vacaciones»): hasta cuándo.
 * Reanudar lo quita. Hasta ese momento el asistente no contesta a nadie de ese negocio.
 */
public interface BusinessPauseRepository {

    Optional<Instant> pausedUntil(BusinessId business);

    void pause(BusinessId business, Instant until);

    void resume(BusinessId business);
}
