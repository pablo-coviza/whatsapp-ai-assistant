package com.pablocoviza.assistant.driven.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.LearnedAnswerRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.LearnedAnswer;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Lo que cualquier implementación de LearnedAnswerRepository tiene que cumplir (docs/panel-negocio.md). */
public abstract class LearnedAnswerRepositoryContract {

    private static final Instant T0 = Instant.parse("2026-10-28T08:00:00Z");

    private final BusinessId business = new BusinessId("negocio-" + UUID.randomUUID().toString().substring(0, 8));

    protected abstract LearnedAnswerRepository repository();

    @Test
    void sinAprendidasNoHayNada() {
        assertThat(repository().list(business)).isEmpty();
        assertThat(repository().remove(business, "no-existe")).isFalse();
    }

    @Test
    void guardaLasRespuestasPorOrdenYSoloLasDeSuNegocio() {
        LearnedAnswerRepository repository = repository();
        LearnedAnswer later = new LearnedAnswer(id(), "¿Hacéis tatuajes?", "No, solo barbería.", T0.plusSeconds(60));
        LearnedAnswer first = new LearnedAnswer(id(), "¿Tenéis parking?", "Hay uno público a 50 m, 1,50 € la hora.", T0);

        repository.add(business, later);
        repository.add(business, first);

        assertThat(repository.list(business)).containsExactly(first, later);
        assertThat(repository.list(new BusinessId("otro-" + business.value()))).isEmpty();
        assertThat(repository.remove(new BusinessId("otro-" + business.value()), first.id())).as("otro negocio no la borra").isFalse();
        assertThat(repository.list(business)).hasSize(2);
    }

    @Test
    void borrarLaQuitaUnaSolaVez() {
        LearnedAnswerRepository repository = repository();
        LearnedAnswer answer = new LearnedAnswer(id(), "¿Hacéis tatuajes?", "No, solo barbería.", T0);
        repository.add(business, answer);

        assertThat(repository.remove(business, answer.id())).isTrue();
        assertThat(repository.remove(business, answer.id())).isFalse();
        assertThat(repository.list(business)).isEmpty();
    }

    private static String id() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }
}
