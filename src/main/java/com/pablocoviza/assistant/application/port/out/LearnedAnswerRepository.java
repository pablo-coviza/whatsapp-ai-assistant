package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.LearnedAnswer;
import java.util.List;

/** Las respuestas aprendidas de cada negocio (docs/panel-negocio.md): parte viva de su ficha. */
public interface LearnedAnswerRepository {

    /** De la más antigua a la más nueva. */
    List<LearnedAnswer> list(BusinessId business);

    void add(BusinessId business, LearnedAnswer answer);

    /** true si existía. */
    boolean remove(BusinessId business, String id);
}
