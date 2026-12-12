package com.pablocoviza.assistant.driven.firestore;

import static com.pablocoviza.assistant.driven.firestore.FirestoreUsageRepository.await;

import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.TransactionOptions;
import com.pablocoviza.assistant.application.port.out.ContactActivityRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * Un documento por negocio y contacto (id: negocio_seudónimo) con la hora del último mensaje del contacto, para
 * saber si la ventana de 24 h está abierta. Solo avanza, y caduca a los dos días (expireAt). Ni teléfono ni texto.
 */
public class FirestoreContactActivityRepository implements ContactActivityRepository {

    static final String CONTACT_ACTIVITY = "contact_activity";
    static final Duration RETENTION = Duration.ofDays(2);
    private static final String LAST_INBOUND_AT = "lastInboundAt";
    private static final TransactionOptions TRANSACTION_OPTIONS =
            TransactionOptions.createReadWriteOptionsBuilder().setNumberOfAttempts(10).build();

    private final Firestore firestore;

    public FirestoreContactActivityRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    @Override
    public void touch(BusinessId business, ContactPseudonym contact, Instant at) {
        DocumentReference doc = document(business, contact);
        Timestamp candidate = timestamp(at);
        await(firestore.runTransaction(transaction -> {
            DocumentSnapshot snapshot = transaction.get(doc).get();
            Timestamp current = snapshot.getTimestamp(LAST_INBOUND_AT);
            if (current == null || current.compareTo(candidate) < 0) {
                transaction.set(doc, Map.of(LAST_INBOUND_AT, candidate, "expireAt", timestamp(at.plus(RETENTION))));
            }
            return null;
        }, TRANSACTION_OPTIONS));
    }

    @Override
    public Optional<Instant> lastInboundAt(BusinessId business, ContactPseudonym contact) {
        Timestamp last = await(document(business, contact).get()).getTimestamp(LAST_INBOUND_AT);
        return Optional.ofNullable(last).map(t -> Instant.ofEpochSecond(t.getSeconds(), t.getNanos()));
    }

    private DocumentReference document(BusinessId business, ContactPseudonym contact) {
        return firestore.collection(CONTACT_ACTIVITY).document(business.value() + "_" + contact.value());
    }

    private static Timestamp timestamp(Instant instant) {
        return Timestamp.ofTimeSecondsAndNanos(instant.getEpochSecond(), 0);
    }
}
