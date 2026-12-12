package com.pablocoviza.assistant.driven.firestore;

import com.google.api.gax.rpc.AbortedException;
import com.google.api.gax.rpc.AlreadyExistsException;
import com.google.cloud.firestore.DocumentReference;
import java.util.Map;
import java.util.concurrent.ExecutionException;

/**
 * Creación atómica "solo si no existe". Con muchas escrituras a la vez sobre
 * el mismo documento, Firestore puede abortar alguna (ABORTED): no se ha
 * escrito nada y se puede reintentar sin riesgo. En el reintento, si otro ya
 * lo creó, llega ALREADY_EXISTS y se devuelve false.
 */
final class FirestoreDocuments {

    static final int MAX_ATTEMPTS = 5;
    private static final long BACKOFF_MILLIS = 50;

    private FirestoreDocuments() {
    }

    static boolean createIfAbsent(DocumentReference doc, Map<String, Object> data) {
        for (int attempt = 1; ; attempt++) {
            try {
                doc.create(data).get();
                return true;
            } catch (ExecutionException e) {
                if (e.getCause() instanceof AlreadyExistsException) {
                    return false;
                }
                if (!(e.getCause() instanceof AbortedException) || attempt == MAX_ATTEMPTS) {
                    throw new FirestoreAccessException("No se pudo crear " + doc.getPath(), e);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new FirestoreAccessException("Interrumpido creando " + doc.getPath(), e);
            }
            sleep(BACKOFF_MILLIS * attempt);
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FirestoreAccessException("Interrumpido esperando para reintentar", e);
        }
    }
}
