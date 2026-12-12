package com.pablocoviza.assistant.driven.firestore;

import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.TransactionOptions;
import com.pablocoviza.assistant.application.port.out.ProposalRepository;
import com.pablocoviza.assistant.domain.agenda.Interval;
import com.pablocoviza.assistant.domain.agenda.Proposal;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Propuestas de cita en agenda_proposals (id aleatorio de 128 bits) y la última de cada contacto en
 * agenda_latest_proposal (id negocio_seudónimo), para el «sí» escrito. Del contacto, solo el seudónimo.
 * Reclamar y cambiar de estado van en transacción: con dos pulsaciones a la vez, solo una ejecuta.
 * Caducan (expireAt) un día después de caducar la propuesta.
 */
public class FirestoreProposalRepository implements ProposalRepository {

    static final String PROPOSALS = "agenda_proposals";
    static final String LATEST = "agenda_latest_proposal";
    static final Duration RETENTION = Duration.ofDays(1);
    private static final TransactionOptions TRANSACTION_OPTIONS =
            TransactionOptions.createReadWriteOptionsBuilder().setNumberOfAttempts(20).build();

    private final Firestore firestore;

    public FirestoreProposalRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    @Override
    public void create(Proposal proposal) {
        if (!FirestoreDocuments.createIfAbsent(ref(proposal.id()), document(proposal))) {
            throw new IllegalStateException("Id de propuesta repetido");
        }
        FirestoreUsageRepository.await(firestore.collection(LATEST)
                .document(proposal.business().value() + "_" + proposal.contact().value())
                .set(Map.of("proposal", proposal.id(), "expireAt", expireAt(proposal))));
    }

    @Override
    public Optional<Proposal> find(String id) {
        DocumentSnapshot doc = FirestoreUsageRepository.await(ref(id).get());
        return doc.exists() ? Optional.of(proposal(doc)) : Optional.empty();
    }

    @Override
    public Optional<String> latestFor(BusinessId business, ContactPseudonym contact) {
        DocumentSnapshot doc = FirestoreUsageRepository.await(
                firestore.collection(LATEST).document(business.value() + "_" + contact.value()).get());
        return Optional.ofNullable(doc.getString("proposal"));
    }

    @Override
    public Claim claim(String id, Instant now, Instant leaseUntil) {
        DocumentReference ref = ref(id);
        return FirestoreUsageRepository.await(firestore.runTransaction(tx -> {
            DocumentSnapshot doc = tx.get(ref).get();
            if (!doc.exists()) {
                return new Claim.Missing();
            }
            Proposal current = proposal(doc);
            boolean fresh = current.state() == Proposal.State.PROPOSED && !current.expiredAt(now);
            boolean abandoned = current.state() == Proposal.State.IN_PROGRESS && !current.leaseUntil().isAfter(now);
            if (!fresh && !abandoned) {
                return new Claim.NotClaimable(current);
            }
            Proposal claimed = current.withState(Proposal.State.IN_PROGRESS, leaseUntil);
            tx.set(ref, document(claimed));
            return new Claim.Claimed(claimed);
        }, TRANSACTION_OPTIONS));
    }

    @Override
    public boolean transition(String id, Proposal.State expected, Proposal.State next) {
        DocumentReference ref = ref(id);
        return FirestoreUsageRepository.await(firestore.runTransaction(tx -> {
            DocumentSnapshot doc = tx.get(ref).get();
            if (!doc.exists()) {
                return false;
            }
            Proposal current = proposal(doc);
            if (current.state() != expected) {
                return false;
            }
            tx.set(ref, document(current.withState(next, current.leaseUntil())));
            return true;
        }, TRANSACTION_OPTIONS));
    }

    private DocumentReference ref(String id) {
        return firestore.collection(PROPOSALS).document(id);
    }

    private static Map<String, Object> document(Proposal p) {
        Map<String, Object> data = new HashMap<>();
        data.put("business", p.business().value());
        data.put("contact", p.contact().value());
        data.put("kind", p.kind().name());
        data.put("service", p.service());
        data.put("start", FirestoreAgenda.timestamp(p.interval().start()));
        data.put("end", FirestoreAgenda.timestamp(p.interval().end()));
        data.put("appointment", p.appointment());
        data.put("createdAt", FirestoreAgenda.timestamp(p.createdAt()));
        data.put("expiresAt", FirestoreAgenda.timestamp(p.expiresAt()));
        data.put("state", p.state().name());
        data.put("leaseUntil", p.leaseUntil() == null ? null : FirestoreAgenda.timestamp(p.leaseUntil()));
        data.put("professional", p.professional());
        data.put("expireAt", expireAt(p));
        return data;
    }

    private static Proposal proposal(DocumentSnapshot doc) {
        Timestamp lease = doc.getTimestamp("leaseUntil");
        return new Proposal(doc.getId(), new BusinessId(doc.getString("business")),
                new ContactPseudonym(doc.getString("contact")), Proposal.Kind.valueOf(doc.getString("kind")),
                doc.getString("service"),
                new Interval(FirestoreAgenda.instant(doc.getTimestamp("start")), FirestoreAgenda.instant(doc.getTimestamp("end"))),
                doc.getString("appointment"), FirestoreAgenda.instant(doc.getTimestamp("createdAt")),
                FirestoreAgenda.instant(doc.getTimestamp("expiresAt")), Proposal.State.valueOf(doc.getString("state")),
                lease == null ? null : FirestoreAgenda.instant(lease), doc.getString("professional"));
    }

    private static Timestamp expireAt(Proposal p) {
        return FirestoreAgenda.timestamp(p.expiresAt().plus(RETENTION));
    }
}
