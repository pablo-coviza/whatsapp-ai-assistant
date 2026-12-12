package com.pablocoviza.assistant.driven.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.ExcludedContactRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.ExcludedContact;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Lo que cualquier implementación de ExcludedContactRepository tiene que cumplir (docs/panel-negocio.md). */
public abstract class ExcludedContactRepositoryContract {

    private static final Instant T0 = Instant.parse("2026-10-28T08:00:00Z");

    private final BusinessId business = new BusinessId("negocio-" + UUID.randomUUID().toString().substring(0, 8));
    private final ContactPseudonym contact = pseudonym();
    private final ContactPseudonym other = pseudonym();

    protected abstract ExcludedContactRepository repository();

    @Test
    void sinExcluirNoHayNadie() {
        assertThat(repository().isExcluded(business, contact)).isFalse();
        assertThat(repository().list(business)).isEmpty();
    }

    @Test
    void excluyeConSusCifrasYLosListaPorOrden() {
        ExcludedContactRepository repository = repository();
        ExcludedContact first = new ExcludedContact(contact, "001", T0);
        ExcludedContact second = new ExcludedContact(other, "002", T0.plusSeconds(60));

        repository.exclude(business, second);
        repository.exclude(business, first);

        assertThat(repository.isExcluded(business, contact)).isTrue();
        assertThat(repository.list(business)).containsExactly(first, second);
        assertThat(repository.list(new BusinessId("otro-" + business.value()))).isEmpty();
        assertThat(repository.isExcluded(new BusinessId("otro-" + business.value()), contact)).isFalse();
    }

    @Test
    void readmitirLoQuitaYRepetirNoDuplica() {
        ExcludedContactRepository repository = repository();

        repository.exclude(business, new ExcludedContact(contact, "001", T0));
        repository.exclude(business, new ExcludedContact(contact, "001", T0.plusSeconds(5)));
        assertThat(repository.list(business)).hasSize(1);

        repository.readmit(business, contact);
        assertThat(repository.isExcluded(business, contact)).isFalse();
        assertThat(repository.list(business)).isEmpty();
        repository.readmit(business, contact);
    }

    private static ContactPseudonym pseudonym() {
        return new ContactPseudonym(UUID.randomUUID().toString().replace("-", "").substring(0, 22));
    }
}
