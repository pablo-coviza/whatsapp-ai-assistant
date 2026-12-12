package com.pablocoviza.assistant.driven.firestore;

import com.google.cloud.firestore.Blob;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.Firestore;
import com.pablocoviza.assistant.application.port.out.ContactSaltRepository;
import java.util.Map;

/**
 * Un documento por contacto, con id HMAC(clave de búsqueda, teléfono) y la sal.
 * Sin expireAt: si caducara, cambiaría el seudónimo. Se borra a mano al
 * suprimir los datos del contacto (art. 17), la última.
 */
public class FirestoreContactSaltRepository implements ContactSaltRepository {

    static final String CONTACT_SALTS = "contact_salts";
    private static final String SALT = "salt";

    private final Firestore firestore;

    public FirestoreContactSaltRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    @Override
    public byte[] saltFor(String lookupId, byte[] newSalt) {
        DocumentReference doc = firestore.collection(CONTACT_SALTS).document(lookupId);
        Blob existing = FirestoreUsageRepository.await(doc.get()).getBlob(SALT);
        if (existing != null) {
            return existing.toBytes();
        }
        if (FirestoreDocuments.createIfAbsent(doc, Map.of(SALT, Blob.fromBytes(newSalt)))) {
            return newSalt.clone();
        }
        // Otra instancia la ha creado a la vez: vale la suya.
        return FirestoreUsageRepository.await(doc.get()).getBlob(SALT).toBytes();
    }
}
