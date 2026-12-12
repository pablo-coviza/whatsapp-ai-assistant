package com.pablocoviza.assistant.domain.agenda;

import com.pablocoviza.assistant.domain.model.BusinessId;
import java.time.Duration;

/** Cuánto guarda la agenda las citas de cada negocio después de acabar (AgendaSettings.retention). */
@FunctionalInterface
public interface AgendaRetention {

    AgendaRetention DEFAULT = business -> AgendaSettings.DEFAULT_RETENTION;

    Duration of(BusinessId business);
}
