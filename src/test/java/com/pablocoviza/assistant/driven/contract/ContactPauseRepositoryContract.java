package com.pablocoviza.assistant.driven.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.ContactPauseRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Lo que cualquier implementación de ContactPauseRepository tiene que cumplir. */
public abstract class ContactPauseRepositoryContract {

    private static final Instant T0 = Instant.parse("2026-10-19T10:00:00Z");

    private final BusinessId business = new BusinessId("negocio-" + UUID.randomUUID().toString().substring(0, 8));
    private final ContactPseudonym contact = new ContactPseudonym(UUID.randomUUID().toString().replace("-", "").substring(0, 22));

    protected abstract ContactPauseRepository repository();

    @Test
    void sinPausaNoHayNada() {
        assertThat(repository().pausedUntil(business, contact)).isEmpty();
    }

    @Test
    void guardaElFinDeLaPausa() {
        ContactPauseRepository repository = repository();

        repository.extendPause(business, contact, T0.plusSeconds(3600));

        assertThat(repository.pausedUntil(business, contact)).contains(T0.plusSeconds(3600));
    }

    @Test
    void soloAlarga() {
        ContactPauseRepository repository = repository();

        repository.extendPause(business, contact, T0.plusSeconds(3600));
        repository.extendPause(business, contact, T0.plusSeconds(7200));
        assertThat(repository.pausedUntil(business, contact)).contains(T0.plusSeconds(7200));

        // Un eco viejo que Meta reenvía no acorta la pausa.
        repository.extendPause(business, contact, T0.plusSeconds(60));
        assertThat(repository.pausedUntil(business, contact)).contains(T0.plusSeconds(7200));
    }

    @Test
    void cadaNegocioYContactoTieneLaSuya() {
        ContactPauseRepository repository = repository();
        BusinessId otherBusiness = new BusinessId("otro-" + business.value());
        ContactPseudonym otherContact = new ContactPseudonym("x" + contact.value().substring(1));

        repository.extendPause(business, contact, T0.plusSeconds(3600));

        assertThat(repository.pausedUntil(otherBusiness, contact)).isEmpty();
        assertThat(repository.pausedUntil(business, otherContact)).isEmpty();
    }

    /** El negocio ha contestado desde su panel: la pausa acaba ya, y volver a pausar funciona como siempre. */
    @Test
    void acabarLaPausaLaQuita() {
        ContactPauseRepository repository = repository();

        repository.extendPause(business, contact, T0.plusSeconds(3600));
        repository.endPause(business, contact);

        assertThat(repository.pausedUntil(business, contact)).isEmpty();
        repository.endPause(business, contact);
        repository.extendPause(business, contact, T0.plusSeconds(60));
        assertThat(repository.pausedUntil(business, contact)).contains(T0.plusSeconds(60));
    }

    @Test
    void conAlargamientosSimultaneosGanaLaMasLarga() throws Exception {
        ContactPauseRepository repository = repository();
        java.util.concurrent.atomic.AtomicInteger next = new java.util.concurrent.atomic.AtomicInteger();

        List<Integer> done = UsageRepositoryContract.runConcurrently(20, () -> {
            int i = next.incrementAndGet();
            repository.extendPause(business, contact, T0.plusSeconds(i * 100L));
            return i;
        });

        assertThat(done).hasSize(20);
        assertThat(repository.pausedUntil(business, contact)).contains(T0.plusSeconds(2000));
    }
}
