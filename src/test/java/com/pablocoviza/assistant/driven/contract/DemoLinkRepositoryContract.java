package com.pablocoviza.assistant.driven.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.DemoLinkRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Lo que cualquier implementación de DemoLinkRepository tiene que cumplir (docs/demo-por-contacto.md). */
public abstract class DemoLinkRepositoryContract {

    private static final Instant T0 = Instant.parse("2026-10-29T10:00:00Z");

    private final BusinessId base = new BusinessId("base-" + UUID.randomUUID().toString().substring(0, 8));
    private final ContactPseudonym contact = new ContactPseudonym(UUID.randomUUID().toString().replace("-", "").substring(0, 22));

    protected abstract DemoLinkRepository repository();

    @Test
    void sinVinculoNoHayNada() {
        assertThat(repository().demoOf(base, contact, T0)).isEmpty();
    }

    @Test
    void guardaLaDemoHastaElFinDelVinculo() {
        DemoLinkRepository repository = repository();

        repository.link(base, contact, "peluqueria-lola", T0.plusSeconds(3600));

        assertThat(repository.demoOf(base, contact, T0)).contains("peluqueria-lola");
        assertThat(repository.demoOf(base, contact, T0.plusSeconds(3599))).contains("peluqueria-lola");
    }

    /** El documento puede seguir ahí un día después de acabar (la caducidad de Firestore): vale la hora, no que exista. */
    @Test
    void unVinculoVencidoNoSeDevuelveAunqueSigaGuardado() {
        DemoLinkRepository repository = repository();

        repository.link(base, contact, "peluqueria-lola", T0.plusSeconds(3600));

        assertThat(repository.demoOf(base, contact, T0.plusSeconds(3600))).as("justo en el final ya no vale").isEmpty();
        assertThat(repository.demoOf(base, contact, T0.plusSeconds(86_400))).isEmpty();
        assertThat(repository.demoOf(base, contact, T0.plusSeconds(3599))).as("y antes, sí").isPresent();
    }

    @Test
    void elUltimoCodigoSustituyeAlVinculoAnterior() {
        DemoLinkRepository repository = repository();

        repository.link(base, contact, "peluqueria-lola", T0.plusSeconds(3600));
        repository.link(base, contact, "barberia-sur", T0.plusSeconds(7200));
        assertThat(repository.demoOf(base, contact, T0)).contains("barberia-sur");
        assertThat(repository.demoOf(base, contact, T0.plusSeconds(5000))).contains("barberia-sur");

        // Sustituye también el plazo, aunque el nuevo sea más corto.
        repository.link(base, contact, "peluqueria-lola", T0.plusSeconds(60));
        assertThat(repository.demoOf(base, contact, T0)).contains("peluqueria-lola");
        assertThat(repository.demoOf(base, contact, T0.plusSeconds(60))).isEmpty();
    }

    @Test
    void unVinculoVencidoSePuedeVolverAActivar() {
        DemoLinkRepository repository = repository();
        repository.link(base, contact, "peluqueria-lola", T0.plusSeconds(60));

        repository.link(base, contact, "peluqueria-lola", T0.plusSeconds(86_400 + 60));

        assertThat(repository.demoOf(base, contact, T0.plusSeconds(86_400))).contains("peluqueria-lola");
    }

    @Test
    void cadaBaseYContactoTieneElSuyo() {
        DemoLinkRepository repository = repository();
        BusinessId otherBase = new BusinessId("otra-" + base.value());
        ContactPseudonym otherContact = new ContactPseudonym("x" + contact.value().substring(1));

        repository.link(base, contact, "peluqueria-lola", T0.plusSeconds(3600));

        assertThat(repository.demoOf(otherBase, contact, T0)).isEmpty();
        assertThat(repository.demoOf(base, otherContact, T0)).isEmpty();
        repository.link(base, otherContact, "barberia-sur", T0.plusSeconds(3600));
        assertThat(repository.demoOf(base, contact, T0)).contains("peluqueria-lola");
        assertThat(repository.demoOf(base, otherContact, T0)).contains("barberia-sur");
    }
}
