package com.pablocoviza.assistant.application.service;

import com.pablocoviza.assistant.application.port.out.AccountDisconnectionRepository;
import com.pablocoviza.assistant.application.port.out.BusinessPauseRepository;
import com.pablocoviza.assistant.application.port.out.ExcludedContactRepository;
import com.pablocoviza.assistant.application.port.out.PendingQuestionRepository;
import com.pablocoviza.assistant.application.service.panel.LearnedAnswers;
import java.util.Objects;

/**
 * Lo que el negocio gobierna desde su panel y la atención consulta en cada mensaje (docs/panel-negocio.md, 5): los
 * contactos excluidos, el asistente callado, las consultas pendientes que se apuntan y las respuestas aprendidas que
 * entran en el prompt. Y, aunque no sea del panel, lo único más que decide si se contesta: si Meta ha avisado de que
 * el número del negocio se ha desconectado de la plataforma (disconnections, account_update).
 */
public record BusinessControls(
        ExcludedContactRepository excluded,
        BusinessPauseRepository pauses,
        PendingQuestionRepository questions,
        LearnedAnswers learned,
        AccountDisconnectionRepository disconnections) {

    public BusinessControls {
        Objects.requireNonNull(excluded, "excluded");
        Objects.requireNonNull(pauses, "pauses");
        Objects.requireNonNull(questions, "questions");
        Objects.requireNonNull(learned, "learned");
        Objects.requireNonNull(disconnections, "disconnections");
    }
}
