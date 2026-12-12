package com.pablocoviza.assistant.support;

import com.pablocoviza.assistant.application.service.BusinessControls;
import com.pablocoviza.assistant.application.service.panel.LearnedAnswers;
import com.pablocoviza.assistant.driven.memory.InMemoryAccountDisconnectionRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryBusinessPauseRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryExcludedContactRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryLearnedAnswerRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryPendingQuestionRepository;
import java.time.Clock;

/** Lo que gobierna el panel y la desconexión del número, todo en memoria, para los tests de la atención. */
public final class TestControls {

    private TestControls() {
    }

    public static BusinessControls inMemory(Clock clock) {
        return new BusinessControls(new InMemoryExcludedContactRepository(), new InMemoryBusinessPauseRepository(),
                new InMemoryPendingQuestionRepository(), new LearnedAnswers(new InMemoryLearnedAnswerRepository(), clock),
                new InMemoryAccountDisconnectionRepository());
    }
}
