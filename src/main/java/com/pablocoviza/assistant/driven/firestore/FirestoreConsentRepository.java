package com.pablocoviza.assistant.driven.firestore;

import static com.pablocoviza.assistant.driven.firestore.FirestoreUsageRepository.await;

import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.pablocoviza.assistant.application.port.out.ConsentRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.ReminderConsent;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * Un documento por negocio y contacto (id: negocio_seudónimo) con la última respuesta al permiso de los
 * recordatorios: sí o no, la versión del texto y cuándo. Caduca al año de la respuesta (expireAt): después se
 * vuelve a preguntar. Ni teléfono ni texto del cliente.
 */
public class FirestoreConsentRepository implements ConsentRepository {

    static final String REMINDER_CONSENTS = "reminder_consents";
    static final Duration RETENTION = Duration.ofDays(365);
    private static final String REMINDERS = "reminders";
    private static final String TEXT_VERSION = "textVersion";
    private static final String AT = "at";

    private final Firestore firestore;

    public FirestoreConsentRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    @Override
    public Optional<ReminderConsent> consent(BusinessId business, ContactPseudonym contact) {
        DocumentSnapshot doc = await(document(business, contact).get());
        Boolean reminders = doc.getBoolean(REMINDERS);
        Timestamp at = doc.getTimestamp(AT);
        if (reminders == null || at == null || doc.getString(TEXT_VERSION) == null) {
            return Optional.empty();
        }
        return Optional.of(new ReminderConsent(reminders, doc.getString(TEXT_VERSION), instant(at)));
    }

    @Override
    public void record(BusinessId business, ContactPseudonym contact, ReminderConsent consent) {
        await(document(business, contact).set(Map.of(
                REMINDERS, consent.reminders(),
                TEXT_VERSION, consent.textVersion(),
                AT, timestamp(consent.at()),
                "expireAt", timestamp(consent.at().plus(RETENTION)))));
    }

    private DocumentReference document(BusinessId business, ContactPseudonym contact) {
        return firestore.collection(REMINDER_CONSENTS).document(business.value() + "_" + contact.value());
    }

    private static Timestamp timestamp(Instant instant) {
        return Timestamp.ofTimeSecondsAndNanos(instant.getEpochSecond(), 0);
    }

    private static Instant instant(Timestamp timestamp) {
        return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
    }
}
