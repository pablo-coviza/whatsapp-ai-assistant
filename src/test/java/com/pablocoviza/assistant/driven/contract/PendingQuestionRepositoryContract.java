package com.pablocoviza.assistant.driven.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.PendingQuestionRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.PendingQuestion;
import com.pablocoviza.assistant.domain.model.PendingQuestion.Status;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Lo que cualquier implementación de PendingQuestionRepository tiene que cumplir (docs/panel-negocio.md). */
public abstract class PendingQuestionRepositoryContract {

    private static final Instant T0 = Instant.parse("2026-10-28T08:00:00Z");

    private final BusinessId business = new BusinessId("negocio-" + UUID.randomUUID().toString().substring(0, 8));
    private final ContactPseudonym contact = new ContactPseudonym(UUID.randomUUID().toString().replace("-", "").substring(0, 22));

    protected abstract PendingQuestionRepository repository();

    @Test
    void sinConsultasNoHayNada() {
        assertThat(repository().pending(business)).isEmpty();
        assertThat(repository().find(business, "no-existe")).isEmpty();
    }

    @Test
    void guardaLaConsultaConSuTelefonoYLasListaPorOrden() {
        PendingQuestionRepository repository = repository();
        PendingQuestion later = question(T0.plusSeconds(60), "34600000002", "002");
        PendingQuestion first = question(T0, "34600000001", "001");

        repository.create(later);
        repository.create(first);

        assertThat(repository.pending(business)).containsExactly(first, later);
        assertThat(repository.find(business, first.id())).contains(first);
        assertThat(repository.find(new BusinessId("otro-" + business.value()), first.id())).as("otro negocio no la ve").isEmpty();
        assertThat(repository.pending(new BusinessId("otro-" + business.value()))).isEmpty();
    }

    @Test
    void crearDosVecesNoCambiaNadaYContestarLaSacaDeLasPendientes() {
        PendingQuestionRepository repository = repository();
        PendingQuestion question = question(T0, "34600000001", "001");

        repository.create(question);
        repository.create(question.with(Status.CERRADA));
        assertThat(repository.find(business, question.id())).contains(question);

        repository.update(question.with(Status.CONTESTADA));
        assertThat(repository.pending(business)).isEmpty();
        assertThat(repository.find(business, question.id())).get().extracting(PendingQuestion::status).isEqualTo(Status.CONTESTADA);

        // Desde otro negocio no se toca; una que no existe, tampoco falla.
        repository.update(new PendingQuestion(question.id(), new BusinessId("otro-" + business.value()), contact, "001",
                new ContactId("34600000001"), T0, Status.PENDIENTE));
        assertThat(repository.find(business, question.id())).get().extracting(PendingQuestion::status).isEqualTo(Status.CONTESTADA);
        repository.update(question(T0, "34600000009", "009"));
    }

    private PendingQuestion question(Instant askedAt, String phone, String hint) {
        return new PendingQuestion(UUID.randomUUID().toString().replace("-", "").substring(0, 16), business, contact, hint,
                new ContactId(phone), askedAt, Status.PENDIENTE);
    }
}
