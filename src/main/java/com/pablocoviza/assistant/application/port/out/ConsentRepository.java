package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.ReminderConsent;
import java.util.Optional;

/**
 * El permiso de cada contacto para los recordatorios, por negocio (docs/recordatorios.md). Sin respuesta, no
 * hay permiso. La última respuesta manda: un «no» después de un «sí» lo quita.
 */
public interface ConsentRepository {

    Optional<ReminderConsent> consent(BusinessId business, ContactPseudonym contact);

    void record(BusinessId business, ContactPseudonym contact, ReminderConsent consent);
}
