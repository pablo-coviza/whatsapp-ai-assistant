package com.pablocoviza.assistant.driven.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.ConsentRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.ReminderConsent;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Lo que cualquier implementación de ConsentRepository tiene que cumplir. */
public abstract class ConsentRepositoryContract {

    private static final Instant T0 = Instant.parse("2026-10-26T17:00:00Z");

    private final BusinessId business = new BusinessId("negocio-" + UUID.randomUUID().toString().substring(0, 8));
    private final ContactPseudonym contact = new ContactPseudonym(UUID.randomUUID().toString().replace("-", "").substring(0, 22));

    protected abstract ConsentRepository repository();

    @Test
    void sinRespuestaNoHayPermiso() {
        assertThat(repository().consent(business, contact)).isEmpty();
    }

    @Test
    void guardaLaUltimaRespuestaConSuVersionYSuHora() {
        ConsentRepository repository = repository();

        repository.record(business, contact, new ReminderConsent(true, "v1", T0));
        assertThat(repository.consent(business, contact)).contains(new ReminderConsent(true, "v1", T0));

        // BAJA después de un sí: la última manda.
        repository.record(business, contact, new ReminderConsent(false, "v1", T0.plusSeconds(600)));
        assertThat(repository.consent(business, contact)).contains(new ReminderConsent(false, "v1", T0.plusSeconds(600)));
    }

    @Test
    void cadaNegocioYContactoTieneElSuyo() {
        ConsentRepository repository = repository();

        repository.record(business, contact, new ReminderConsent(true, "v1", T0));

        assertThat(repository.consent(new BusinessId("otro-" + business.value()), contact)).isEmpty();
        assertThat(repository.consent(business, new ContactPseudonym("x" + contact.value().substring(1)))).isEmpty();
    }
}
