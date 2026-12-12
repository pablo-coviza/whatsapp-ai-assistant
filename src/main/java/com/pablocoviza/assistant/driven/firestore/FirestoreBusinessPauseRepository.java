package com.pablocoviza.assistant.driven.firestore;

import static com.pablocoviza.assistant.driven.firestore.FirestoreUsageRepository.await;

import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.Firestore;
import com.pablocoviza.assistant.application.port.out.BusinessPauseRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/** Un documento por negocio con hasta cuándo está callado el asistente; caduca (expireAt) a esa misma hora. */
public class FirestoreBusinessPauseRepository implements BusinessPauseRepository {

    static final String BUSINESS_PAUSES = "business_pauses";
    private static final String UNTIL = "until";

    private final Firestore firestore;

    public FirestoreBusinessPauseRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    @Override
    public Optional<Instant> pausedUntil(BusinessId business) {
        Timestamp until = await(document(business).get()).getTimestamp(UNTIL);
        return Optional.ofNullable(until).map(t -> Instant.ofEpochSecond(t.getSeconds(), t.getNanos()));
    }

    @Override
    public void pause(BusinessId business, Instant until) {
        Timestamp timestamp = Timestamp.ofTimeSecondsAndNanos(until.getEpochSecond(), 0);
        await(document(business).set(Map.of(UNTIL, timestamp, "expireAt", timestamp)));
    }

    @Override
    public void resume(BusinessId business) {
        await(document(business).delete());
    }

    private DocumentReference document(BusinessId business) {
        return firestore.collection(BUSINESS_PAUSES).document(business.value());
    }
}
