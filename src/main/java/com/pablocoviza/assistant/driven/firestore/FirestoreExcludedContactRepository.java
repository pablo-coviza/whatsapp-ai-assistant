package com.pablocoviza.assistant.driven.firestore;

import static com.pablocoviza.assistant.driven.firestore.FirestoreUsageRepository.await;

import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.pablocoviza.assistant.application.port.out.ExcludedContactRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.ExcludedContact;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Un documento por negocio y contacto (id: negocio_seudónimo) con las tres últimas cifras y desde cuándo. Caduca al
 * año (expireAt): si el negocio lo quiere para siempre, lo vuelve a poner. Nunca el número.
 */
public class FirestoreExcludedContactRepository implements ExcludedContactRepository {

    static final String EXCLUDED_CONTACTS = "excluded_contacts";
    static final Duration RETENTION = Duration.ofDays(365);

    private final Firestore firestore;

    public FirestoreExcludedContactRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    @Override
    public boolean isExcluded(BusinessId business, ContactPseudonym contact) {
        return await(document(business, contact).get()).exists();
    }

    @Override
    public List<ExcludedContact> list(BusinessId business) {
        List<ExcludedContact> result = new ArrayList<>();
        for (DocumentSnapshot doc : await(firestore.collection(EXCLUDED_CONTACTS)
                .whereEqualTo("business", business.value()).get()).getDocuments()) {
            result.add(new ExcludedContact(new ContactPseudonym(doc.getString("contact")), doc.getString("hint"),
                    instant(doc.getTimestamp("since"))));
        }
        result.sort(Comparator.comparing(ExcludedContact::since).thenComparing(c -> c.contact().value()));
        return result;
    }

    @Override
    public void exclude(BusinessId business, ExcludedContact contact) {
        await(document(business, contact.contact()).set(Map.of(
                "business", business.value(),
                "contact", contact.contact().value(),
                "hint", contact.hint(),
                "since", timestamp(contact.since()),
                "expireAt", timestamp(contact.since().plus(RETENTION)))));
    }

    @Override
    public void readmit(BusinessId business, ContactPseudonym contact) {
        await(document(business, contact).delete());
    }

    private DocumentReference document(BusinessId business, ContactPseudonym contact) {
        return firestore.collection(EXCLUDED_CONTACTS).document(business.value() + "_" + contact.value());
    }

    private static Timestamp timestamp(Instant instant) {
        return Timestamp.ofTimeSecondsAndNanos(instant.getEpochSecond(), 0);
    }

    private static Instant instant(Timestamp timestamp) {
        return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
    }
}
