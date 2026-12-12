package com.pablocoviza.assistant.driven.firestore;

import static com.pablocoviza.assistant.driven.firestore.FirestoreUsageRepository.await;

import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.pablocoviza.assistant.application.port.out.DemoProfileRepository;
import com.pablocoviza.assistant.domain.model.DemoProfile;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * Los perfiles de demo (docs/demo-por-contacto.md), un documento por perfil con su id como id: ficha (el YAML entero),
 * version (entero, empieza en 1) y updatedAt (la hora de la subida, un timestamp). Son datos públicos del negocio
 * interesado, no de un cliente: Firestore no los borra solo, a propósito (FirestoreTtlInfraTest lo comprueba), como las
 * respuestas aprendidas; que un perfil deje de valer a los 30 días de subirlo lo decide la app con updatedAt
 * (DemoProfiles). Los escribe el script de la demo por REST; la app solo los lee, y save es para los tests. Sin ficha,
 * versión o updatedAt, el documento es un error, no un perfil.
 */
public class FirestoreDemoProfileRepository implements DemoProfileRepository {

    static final String DEMO_PROFILES = "demo_profiles";
    private static final String FICHA = "ficha";
    private static final String VERSION = "version";
    private static final String UPDATED_AT = "updatedAt";

    private final Firestore firestore;

    public FirestoreDemoProfileRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    @Override
    public Optional<DemoProfile> find(String id) {
        DocumentSnapshot doc = await(firestore.collection(DEMO_PROFILES).document(id).get());
        if (!doc.exists()) {
            return Optional.empty();
        }
        String ficha = doc.getString(FICHA);
        Long version = doc.getLong(VERSION);
        Timestamp updatedAt = doc.getTimestamp(UPDATED_AT);
        if (ficha == null || version == null || updatedAt == null) {
            throw new IllegalStateException("El perfil de demo " + id + " no tiene ficha, versión o updatedAt");
        }
        return Optional.of(new DemoProfile(id, version, ficha,
                Instant.ofEpochSecond(updatedAt.getSeconds(), updatedAt.getNanos())));
    }

    @Override
    public void save(DemoProfile profile) {
        await(firestore.collection(DEMO_PROFILES).document(profile.id()).set(Map.of(
                FICHA, profile.yaml(),
                VERSION, profile.version(),
                UPDATED_AT, Timestamp.ofTimeSecondsAndNanos(profile.updatedAt().getEpochSecond(),
                        profile.updatedAt().getNano()))));
    }
}
