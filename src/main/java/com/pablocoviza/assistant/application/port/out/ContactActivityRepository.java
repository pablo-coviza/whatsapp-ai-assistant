package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.time.Instant;
import java.util.Optional;

/**
 * Cuándo escribió por última vez cada contacto a cada negocio: con eso se sabe si la ventana de 24 h de
 * WhatsApp está abierta antes de escribirle sin que él haya escrito (el recordatorio va como mensaje libre, que
 * es de servicio, o con plantilla). Solo la hora, por seudónimo; caduca sola a los dos días.
 */
public interface ContactActivityRepository {

    /** Un mensaje del contacto a esa hora. Solo avanza: un reenvío viejo no la atrasa. */
    void touch(BusinessId business, ContactPseudonym contact, Instant at);

    Optional<Instant> lastInboundAt(BusinessId business, ContactPseudonym contact);
}
