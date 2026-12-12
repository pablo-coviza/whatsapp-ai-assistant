package com.pablocoviza.assistant.application.service.panel;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.LearnedAnswerRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.LearnedAnswer;
import com.pablocoviza.assistant.driven.memory.InMemoryLearnedAnswerRepository;
import com.pablocoviza.assistant.support.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** La caché de 60 s de las respuestas aprendidas: una lectura por minuto y por negocio, y vacía al escribir. */
class LearnedAnswersTest {

    private static final BusinessId CENTRO = new BusinessId("barberia-centro");
    private static final Instant T0 = Instant.parse("2026-10-28T08:00:00Z");

    private final MutableClock clock = new MutableClock(T0, ZoneOffset.UTC);
    private final InMemoryLearnedAnswerRepository repository = new InMemoryLearnedAnswerRepository();
    private final AtomicInteger reads = new AtomicInteger();
    private final LearnedAnswers learned = new LearnedAnswers(new LearnedAnswerRepository() {
        @Override
        public List<LearnedAnswer> list(BusinessId business) {
            reads.incrementAndGet();
            return repository.list(business);
        }

        @Override
        public void add(BusinessId business, LearnedAnswer answer) {
            repository.add(business, answer);
        }

        @Override
        public boolean remove(BusinessId business, String id) {
            return repository.remove(business, id);
        }
    }, clock);

    @Test
    void leeUnaVezPorMinutoYVuelveALeerAlEscribir() {
        LearnedAnswer answer = new LearnedAnswer("a1", "¿Parking?", "Sí, público.", T0);

        assertThat(learned.list(CENTRO)).isEmpty();
        assertThat(learned.list(CENTRO)).isEmpty();
        assertThat(reads).hasValue(1);

        clock.advance(Duration.ofSeconds(59));
        learned.list(CENTRO);
        assertThat(reads).hasValue(1);
        clock.advance(Duration.ofSeconds(1));
        learned.list(CENTRO);
        assertThat(reads).hasValue(2);

        learned.add(CENTRO, answer);
        assertThat(learned.list(CENTRO)).containsExactly(answer);
        assertThat(reads).hasValue(3);
        assertThat(learned.remove(CENTRO, "a1")).isTrue();
        assertThat(learned.list(CENTRO)).isEmpty();
        assertThat(learned.list(new BusinessId("otro"))).as("cada negocio, su caché").isEmpty();
        assertThat(reads).hasValue(5);
    }

    @Test
    void siFallaLaAtencionSigueSinEllas() {
        LearnedAnswers broken = new LearnedAnswers(new LearnedAnswerRepository() {
            @Override
            public List<LearnedAnswer> list(BusinessId business) {
                throw new IllegalStateException("Firestore caído");
            }

            @Override
            public void add(BusinessId business, LearnedAnswer answer) {
            }

            @Override
            public boolean remove(BusinessId business, String id) {
                return false;
            }
        }, clock);

        assertThat(broken.listOrEmpty(CENTRO)).isEmpty();
    }
}
