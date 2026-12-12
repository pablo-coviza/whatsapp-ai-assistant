package com.pablocoviza.assistant.driven.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.application.port.out.ProposalRepository;
import com.pablocoviza.assistant.application.port.out.ProposalRepository.Claim;
import com.pablocoviza.assistant.domain.agenda.Interval;
import com.pablocoviza.assistant.domain.agenda.Proposal;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Lo que cualquier ProposalRepository tiene que cumplir: una sola pulsación ejecuta cada propuesta. */
public abstract class ProposalRepositoryContract {

    private static final Instant NOW = Instant.parse("2026-10-26T09:00:00Z");

    private final BusinessId business = new BusinessId("negocio-" + UUID.randomUUID().toString().substring(0, 8));
    private final ContactPseudonym contact = new ContactPseudonym(UUID.randomUUID().toString().replace("-", "").substring(0, 22));

    protected abstract ProposalRepository repository();

    @Test
    void guardaLeeYApuntaLaUltimaDelContacto() {
        ProposalRepository repository = repository();
        Proposal first = proposal(Proposal.Kind.BOOK, null);
        Proposal second = proposal(Proposal.Kind.CANCEL, "cita-1");

        repository.create(first);
        repository.create(second);

        assertThat(repository.find(first.id())).contains(first);
        assertThat(repository.find(second.id())).contains(second);
        assertThat(repository.find(id())).isEmpty();
        assertThat(repository.latestFor(business, contact)).contains(second.id());
        assertThat(repository.latestFor(new BusinessId("otro-" + business.value()), contact)).isEmpty();
        assertThatThrownBy(() -> repository.create(first)).as("id repetido").isInstanceOf(IllegalStateException.class);
    }

    @Test
    void soloSeReclamaUnaVezHastaQueVenceElPlazo() {
        ProposalRepository repository = repository();
        Proposal proposal = proposal(Proposal.Kind.BOOK, null);
        repository.create(proposal);

        Claim first = repository.claim(proposal.id(), NOW, NOW.plusSeconds(60));
        Claim second = repository.claim(proposal.id(), NOW.plusSeconds(30), NOW.plusSeconds(90));
        Claim afterLease = repository.claim(proposal.id(), NOW.plusSeconds(60), NOW.plusSeconds(120));

        assertThat(first).isEqualTo(new Claim.Claimed(proposal.withState(Proposal.State.IN_PROGRESS, NOW.plusSeconds(60))));
        assertThat(second).isEqualTo(new Claim.NotClaimable(proposal.withState(Proposal.State.IN_PROGRESS, NOW.plusSeconds(60))));
        assertThat(afterLease).as("la pulsación anterior se cortó: se repite con la misma clave")
                .isEqualTo(new Claim.Claimed(proposal.withState(Proposal.State.IN_PROGRESS, NOW.plusSeconds(120))));
    }

    @Test
    void unaCaducadaOAcabadaNoSeReclama() {
        ProposalRepository repository = repository();
        Proposal proposal = proposal(Proposal.Kind.BOOK, null);
        repository.create(proposal);

        assertThat(repository.claim(proposal.id(), proposal.expiresAt(), proposal.expiresAt().plusSeconds(60)))
                .isEqualTo(new Claim.NotClaimable(proposal));
        assertThat(repository.claim(id(), NOW, NOW.plusSeconds(60))).isEqualTo(new Claim.Missing());

        Proposal other = proposal(Proposal.Kind.BOOK, null);
        repository.create(other);
        repository.claim(other.id(), NOW, NOW.plusSeconds(60));
        assertThat(repository.transition(other.id(), Proposal.State.IN_PROGRESS, Proposal.State.DONE)).isTrue();
        assertThat(repository.claim(other.id(), NOW.plusSeconds(600), NOW.plusSeconds(660)))
                .isEqualTo(new Claim.NotClaimable(other.withState(Proposal.State.DONE, NOW.plusSeconds(60))));
    }

    @Test
    void cambiaDeEstadoSoloDesdeElEsperado() {
        ProposalRepository repository = repository();
        Proposal proposal = proposal(Proposal.Kind.RESCHEDULE, "cita-1");
        repository.create(proposal);

        assertThat(repository.transition(proposal.id(), Proposal.State.IN_PROGRESS, Proposal.State.DONE)).isFalse();
        assertThat(repository.transition(proposal.id(), Proposal.State.PROPOSED, Proposal.State.DISCARDED)).isTrue();
        assertThat(repository.transition(proposal.id(), Proposal.State.PROPOSED, Proposal.State.DISCARDED)).isFalse();
        assertThat(repository.transition(id(), Proposal.State.PROPOSED, Proposal.State.DISCARDED)).isFalse();
        assertThat(repository.find(proposal.id())).get().extracting(Proposal::state).isEqualTo(Proposal.State.DISCARDED);
    }

    @Test
    void conPulsacionesSimultaneasSoloUnaReclama() throws Exception {
        ProposalRepository repository = repository();
        Proposal proposal = proposal(Proposal.Kind.BOOK, null);
        repository.create(proposal);

        List<Claim> claims = UsageRepositoryContract.runConcurrently(20, () -> repository.claim(proposal.id(), NOW, NOW.plusSeconds(60)));

        assertThat(claims).filteredOn(Claim.Claimed.class::isInstance).hasSize(1);
        assertThat(claims).filteredOn(Claim.NotClaimable.class::isInstance).hasSize(19);
    }

    @Test
    void guardaElProfesionalPedido() {
        ProposalRepository repository = repository();
        Proposal proposal = new Proposal(id(), business, contact, Proposal.Kind.BOOK, "s01",
                new Interval(Instant.parse("2026-10-27T09:00:00Z"), Instant.parse("2026-10-27T09:30:00Z")), null,
                NOW, NOW.plusSeconds(900), Proposal.State.PROPOSED, null, "p02");

        repository.create(proposal);

        assertThat(repository.find(proposal.id())).contains(proposal);
        assertThat(repository.find(proposal.id()).orElseThrow().professional()).isEqualTo("p02");
    }

    private Proposal proposal(Proposal.Kind kind, String appointment) {
        return new Proposal(id(), business, contact, kind, "s01",
                new Interval(Instant.parse("2026-10-27T09:00:00Z"), Instant.parse("2026-10-27T09:30:00Z")), appointment,
                NOW, NOW.plusSeconds(900), Proposal.State.PROPOSED, null);
    }

    private static String id() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 22);
    }
}
