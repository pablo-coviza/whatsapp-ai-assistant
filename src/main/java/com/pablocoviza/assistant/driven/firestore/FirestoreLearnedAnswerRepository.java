package com.pablocoviza.assistant.driven.firestore;

import static com.pablocoviza.assistant.driven.firestore.FirestoreUsageRepository.await;

import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.pablocoviza.assistant.application.port.out.LearnedAnswerRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.LearnedAnswer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Las respuestas aprendidas de cada negocio (id: negocio_id). Son ficha del negocio, no texto de clientes: no
 * caducan (sin expireAt, a propósito: FirestoreTtlInfraTest lo comprueba).
 */
public class FirestoreLearnedAnswerRepository implements LearnedAnswerRepository {

    static final String LEARNED_ANSWERS = "learned_answers";

    private final Firestore firestore;

    public FirestoreLearnedAnswerRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    @Override
    public List<LearnedAnswer> list(BusinessId business) {
        List<LearnedAnswer> result = new ArrayList<>();
        for (DocumentSnapshot doc : await(firestore.collection(LEARNED_ANSWERS)
                .whereEqualTo("business", business.value()).get()).getDocuments()) {
            Timestamp at = doc.getTimestamp("at");
            result.add(new LearnedAnswer(doc.getString("id"), doc.getString("question"), doc.getString("answer"),
                    Instant.ofEpochSecond(at.getSeconds(), at.getNanos())));
        }
        result.sort(Comparator.comparing(LearnedAnswer::at).thenComparing(LearnedAnswer::id));
        return result;
    }

    @Override
    public void add(BusinessId business, LearnedAnswer answer) {
        await(document(business, answer.id()).set(Map.of(
                "business", business.value(),
                "id", answer.id(),
                "question", answer.question(),
                "answer", answer.answer(),
                "at", Timestamp.ofTimeSecondsAndNanos(answer.at().getEpochSecond(), 0))));
    }

    @Override
    public boolean remove(BusinessId business, String id) {
        DocumentReference ref = document(business, id);
        if (!await(ref.get()).exists()) {
            return false;
        }
        await(ref.delete());
        return true;
    }

    private DocumentReference document(BusinessId business, String id) {
        return firestore.collection(LEARNED_ANSWERS).document(business.value() + "_" + id);
    }
}
