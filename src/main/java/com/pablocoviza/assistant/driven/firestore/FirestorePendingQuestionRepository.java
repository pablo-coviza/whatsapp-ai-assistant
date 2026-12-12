package com.pablocoviza.assistant.driven.firestore;

import static com.pablocoviza.assistant.driven.firestore.FirestoreUsageRepository.await;

import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.pablocoviza.assistant.application.port.out.PendingQuestionRepository;
import com.pablocoviza.assistant.application.service.TextCipher;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.PendingQuestion;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Una consulta pendiente por documento, con el teléfono cifrado (TextCipher con la etiqueta «consultas») y
 * caducidad a los 7 días de la pregunta. Una consulta cuyo teléfono no se puede leer (otra clave) no sale.
 */
public class FirestorePendingQuestionRepository implements PendingQuestionRepository {

    static final String PENDING_QUESTIONS = "pending_questions";
    public static final String PHONE_LABEL = "consultas";

    private final Firestore firestore;
    private final TextCipher phoneCipher;

    public FirestorePendingQuestionRepository(Firestore firestore, TextCipher phoneCipher) {
        this.firestore = firestore;
        this.phoneCipher = phoneCipher;
    }

    @Override
    public void create(PendingQuestion q) {
        FirestoreDocuments.createIfAbsent(document(q.id()), Map.of(
                "business", q.business().value(),
                "contact", q.contact().value(),
                "hint", q.hint(),
                "phone", phoneCipher.encrypt(q.phone().phoneNumber()),
                "askedAt", timestamp(q.askedAt()),
                "status", q.status().name(),
                "expireAt", timestamp(q.askedAt().plus(PendingQuestion.RETENTION))));
    }

    @Override
    public List<PendingQuestion> pending(BusinessId business) {
        List<PendingQuestion> result = new ArrayList<>();
        for (DocumentSnapshot doc : await(firestore.collection(PENDING_QUESTIONS)
                .whereEqualTo("business", business.value()).get()).getDocuments()) {
            question(doc).filter(q -> q.status() == PendingQuestion.Status.PENDIENTE).ifPresent(result::add);
        }
        result.sort(Comparator.comparing(PendingQuestion::askedAt).thenComparing(PendingQuestion::id));
        return result;
    }

    @Override
    public Optional<PendingQuestion> find(BusinessId business, String id) {
        return question(await(document(id).get())).filter(q -> q.business().equals(business));
    }

    @Override
    public void update(PendingQuestion q) {
        if (find(q.business(), q.id()).isEmpty()) {
            return;
        }
        await(document(q.id()).update("status", q.status().name()));
    }

    private Optional<PendingQuestion> question(DocumentSnapshot doc) {
        if (!doc.exists()) {
            return Optional.empty();
        }
        return phoneCipher.decrypt(doc.getString("phone")).map(phone -> new PendingQuestion(doc.getId(),
                new BusinessId(doc.getString("business")), new ContactPseudonym(doc.getString("contact")), doc.getString("hint"),
                new ContactId(phone), instant(doc.getTimestamp("askedAt")), PendingQuestion.Status.valueOf(doc.getString("status"))));
    }

    private DocumentReference document(String id) {
        return firestore.collection(PENDING_QUESTIONS).document(id);
    }

    private static Timestamp timestamp(Instant instant) {
        return Timestamp.ofTimeSecondsAndNanos(instant.getEpochSecond(), 0);
    }

    private static Instant instant(Timestamp timestamp) {
        return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
    }
}
