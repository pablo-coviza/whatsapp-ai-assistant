package com.pablocoviza.assistant.driven.firestore;

import com.google.cloud.Timestamp;
import com.google.cloud.firestore.Firestore;
import com.pablocoviza.assistant.application.port.out.ProcessedMessageRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * Un documento por wamid, creado solo si no existe: si ya existe, el
 * mensaje es un reenvío. expireAt (timestamp de Meta más la retención) deja
 * que la política de TTL lo borre.
 */
public class FirestoreProcessedMessageRepository implements ProcessedMessageRepository {

    static final String PROCESSED_MESSAGES = "processed_messages";

    private final Firestore firestore;
    private final Duration retention;

    public FirestoreProcessedMessageRepository(Firestore firestore, Duration retention) {
        this.firestore = firestore;
        this.retention = retention;
    }

    @Override
    public boolean registerIfNew(String messageRef, Instant sentAt) {
        Timestamp expireAt = Timestamp.ofTimeSecondsAndNanos(sentAt.plus(retention).getEpochSecond(), 0);
        return FirestoreDocuments.createIfAbsent(
                firestore.collection(PROCESSED_MESSAGES).document(documentId(messageRef)),
                Map.of("expireAt", expireAt));
    }

    @Override
    public boolean isRegistered(String messageRef) {
        return FirestoreUsageRepository.await(firestore.collection(PROCESSED_MESSAGES).document(documentId(messageRef)).get())
                .exists();
    }

    static String documentId(String messageRef) {
        return messageRef.replace('/', '_');
    }
}
