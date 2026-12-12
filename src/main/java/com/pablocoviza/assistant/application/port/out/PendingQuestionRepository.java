package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.PendingQuestion;
import java.util.List;
import java.util.Optional;

/** Las consultas pendientes de cada negocio (docs/panel-negocio.md): una semana, con el teléfono cifrado. */
public interface PendingQuestionRepository {

    void create(PendingQuestion question);

    /** Las pendientes del negocio, de la más antigua a la más nueva. */
    List<PendingQuestion> pending(BusinessId business);

    Optional<PendingQuestion> find(BusinessId business, String id);

    /** Cambia el estado; no hace nada si no existe o es de otro negocio. */
    void update(PendingQuestion question);
}
