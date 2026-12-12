package com.pablocoviza.assistant.driven.firestore;

import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.TransactionOptions;
import com.pablocoviza.assistant.application.port.out.ContactPauseRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * Un documento por negocio y contacto (id: negocio_seudónimo), con la hora hasta
 * la que el asistente se calla y expireAt para la política de TTL de Firestore.
 * Ni teléfono, ni texto, ni wamid. La transacción solo alarga la pausa. El TTL
 * puede tardar hasta un día en borrar: por eso se compara la hora guardada, no
 * la existencia del documento.
 */
public class FirestoreContactPauseRepository implements ContactPauseRepository {

    static final String CONTACT_PAUSES = "contact_pauses";
    private static final String UNTIL = "until";
    private static final TransactionOptions TRANSACTION_OPTIONS =
            TransactionOptions.createReadWriteOptionsBuilder().setNumberOfAttempts(10).build();

    private final Firestore firestore;

    public FirestoreContactPauseRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    @Override
    public void extendPause(BusinessId business, ContactPseudonym contact, Instant until) {
        DocumentReference doc = document(business, contact);
        Timestamp requested = timestamp(until);
        FirestoreUsageRepository.await(firestore.runTransaction(transaction -> {
            DocumentSnapshot snapshot = transaction.get(doc).get();
            Timestamp current = snapshot.getTimestamp(UNTIL);
            if (current == null || current.compareTo(requested) < 0) {
                transaction.set(doc, Map.of(UNTIL, requested, "expireAt", requested));
            }
            return null;
        }, TRANSACTION_OPTIONS));
    }

    @Override
    public Optional<Instant> pausedUntil(BusinessId business, ContactPseudonym contact) {
        Timestamp until = FirestoreUsageRepository.await(document(business, contact).get()).getTimestamp(UNTIL);
        return Optional.ofNullable(until).map(t -> Instant.ofEpochSecond(t.getSeconds(), t.getNanos()));
    }

    @Override
    public void endPause(BusinessId business, ContactPseudonym contact) {
        FirestoreUsageRepository.await(document(business, contact).delete());
    }

    private DocumentReference document(BusinessId business, ContactPseudonym contact) {
        return firestore.collection(CONTACT_PAUSES).document(business.value() + "_" + contact.value());
    }

    /** A segundos: no hace falta más y el contrato compara lo mismo en memoria y en Firestore. */
    private static Timestamp timestamp(Instant instant) {
        return Timestamp.ofTimeSecondsAndNanos(instant.getEpochSecond(), 0);
    }
}
