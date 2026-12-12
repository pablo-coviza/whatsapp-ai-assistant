package com.pablocoviza.assistant.driven.firestore;

import static com.pablocoviza.assistant.driven.firestore.FirestoreUsageRepository.await;

import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.pablocoviza.assistant.application.port.out.DemoLinkRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * Un documento por negocio base y contacto (id: base_seudónimo), con la demo a la que está vinculado, hasta cuándo
 * (until) y expireAt para la política de TTL de Firestore. Ni teléfono, ni texto, ni wamid. El TTL puede tardar hasta un
 * día en borrar: por eso se compara la hora guardada con la de ahora, no la existencia del documento.
 */
public class FirestoreDemoLinkRepository implements DemoLinkRepository {

    static final String DEMO_LINKS = "demo_links";
    private static final String DEMO = "demo";
    private static final String UNTIL = "until";

    private final Firestore firestore;

    public FirestoreDemoLinkRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    @Override
    public Optional<String> demoOf(BusinessId base, ContactPseudonym contact, Instant now) {
        DocumentSnapshot doc = await(document(base, contact).get());
        Timestamp until = doc.getTimestamp(UNTIL);
        String demo = doc.getString(DEMO);
        if (until == null || demo == null || !Instant.ofEpochSecond(until.getSeconds(), until.getNanos()).isAfter(now)) {
            return Optional.empty();
        }
        return Optional.of(demo);
    }

    @Override
    public void link(BusinessId base, ContactPseudonym contact, String demo, Instant until) {
        Timestamp end = timestamp(until);
        await(document(base, contact).set(Map.of(DEMO, demo, UNTIL, end, "expireAt", end)));
    }

    private DocumentReference document(BusinessId base, ContactPseudonym contact) {
        return firestore.collection(DEMO_LINKS).document(base.value() + "_" + contact.value());
    }

    /** A segundos: no hace falta más y el contrato compara lo mismo en memoria y en Firestore. */
    private static Timestamp timestamp(Instant instant) {
        return Timestamp.ofTimeSecondsAndNanos(instant.getEpochSecond(), 0);
    }
}
