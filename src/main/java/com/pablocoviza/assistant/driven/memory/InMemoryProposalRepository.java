package com.pablocoviza.assistant.driven.memory;

import com.pablocoviza.assistant.application.port.out.ProposalRepository;
import com.pablocoviza.assistant.domain.agenda.Proposal;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** Propuestas en memoria, para desarrollo y tests: una sola instancia. Mismo contrato que la de Firestore. */
public class InMemoryProposalRepository implements ProposalRepository {

    private final Map<String, Proposal> byId = new HashMap<>();
    private final Map<String, String> latest = new HashMap<>();

    @Override
    public synchronized void create(Proposal proposal) {
        if (byId.putIfAbsent(proposal.id(), proposal) != null) {
            throw new IllegalStateException("Id de propuesta repetido");
        }
        latest.put(key(proposal.business(), proposal.contact()), proposal.id());
    }

    @Override
    public synchronized Optional<Proposal> find(String id) {
        return Optional.ofNullable(byId.get(id));
    }

    @Override
    public synchronized Optional<String> latestFor(BusinessId business, ContactPseudonym contact) {
        return Optional.ofNullable(latest.get(key(business, contact)));
    }

    @Override
    public synchronized Claim claim(String id, Instant now, Instant leaseUntil) {
        Proposal current = byId.get(id);
        if (current == null) {
            return new Claim.Missing();
        }
        boolean fresh = current.state() == Proposal.State.PROPOSED && !current.expiredAt(now);
        boolean abandoned = current.state() == Proposal.State.IN_PROGRESS && !current.leaseUntil().isAfter(now);
        if (!fresh && !abandoned) {
            return new Claim.NotClaimable(current);
        }
        Proposal claimed = current.withState(Proposal.State.IN_PROGRESS, leaseUntil);
        byId.put(id, claimed);
        return new Claim.Claimed(claimed);
    }

    @Override
    public synchronized boolean transition(String id, Proposal.State expected, Proposal.State next) {
        Proposal current = byId.get(id);
        if (current == null || current.state() != expected) {
            return false;
        }
        byId.put(id, current.withState(next, current.leaseUntil()));
        return true;
    }

    private static String key(BusinessId business, ContactPseudonym contact) {
        return business.value() + "_" + contact.value();
    }
}
