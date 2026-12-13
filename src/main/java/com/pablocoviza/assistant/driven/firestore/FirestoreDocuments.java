package com.pablocoviza.assistant.driven.firestore;

import com.google.api.gax.rpc.AbortedException;
import com.google.api.gax.rpc.AlreadyExistsException;
import com.google.cloud.firestore.DocumentReference;
import java.util.Map;
import java.util.concurrent.ExecutionException;

/**
 * Creación atómica "solo si no existe". Con muchas escrituras a la vez sobre
 * el mismo documento, Firestore puede abortar alguna (ABORTED): no se ha
 * escrito nada y se puede reintentar sin riesgo. Antes de reintentar se mira
 * si otro ya lo ha creado: entonces se devuelve false sin volver a competir.
 * Sin esa lectura, veinte primeros mensajes a la vez del mismo contacto
 * agotaban los cinco intentos de alguno contra el emulador («Transaction lock
 * timeout», CI del 12/12/2026), con el documento ya creado por otro. Si la
 * lectura falla o no lo encuentra, se reintenta como antes y, si otro lo crea
 * entretanto, llega ALREADY_EXISTS y se devuelve false.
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
                if (!(e.getCause() instanceof AbortedException)) {
                    throw new FirestoreAccessException("No se pudo crear " + doc.getPath(), e);
                }
                if (exists(doc)) {
                    return false;
                }
                if (attempt == MAX_ATTEMPTS) {
                    throw new FirestoreAccessException("No se pudo crear " + doc.getPath(), e);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new FirestoreAccessException("Interrumpido creando " + doc.getPath(), e);
            }
            sleep(BACKOFF_MILLIS * attempt);
        }
    }

    /** Si el documento ya está. Una lectura que falla cuenta como «no se sabe»: se sigue intentando crearlo. */
    private static boolean exists(DocumentReference doc) {
        try {
            return doc.get().get().exists();
        } catch (ExecutionException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FirestoreAccessException("Interrumpido leyendo " + doc.getPath(), e);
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
