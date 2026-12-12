package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import java.util.List;
import java.util.Optional;

public interface BusinessRepository {

    Optional<Business> findByPhoneNumberId(String phoneNumberId);

    Optional<Business> findById(BusinessId id);

    /** El negocio cuyo correo de avisos es ese (sin distinguir mayúsculas), para el enlace del panel. */
    Optional<Business> findByOwnerEmail(String email);

    /**
     * Los negocios cuyo número cuelga de esa cuenta de WhatsApp (WABA), la que Meta pone en cada account_update.
     * Normalmente uno; ninguno si la cuenta no es de ningún negocio de la ficha, y más de uno si dos fichas
     * repiten el mismo waba-id. Por defecto, ninguno: lo implementa quien tenga las fichas.
     */
    default List<Business> findByWabaId(String wabaId) {
        return List.of();
    }
}
