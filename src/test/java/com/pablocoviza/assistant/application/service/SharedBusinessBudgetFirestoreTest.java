package com.pablocoviza.assistant.application.service;

import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreOptions;
import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.driven.firestore.FirestoreUsageRepository;
import java.time.Clock;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * El negocio con WhatsApp y web con los contadores en el emulador de Firestore: el mismo mes, el mismo corte y un
 * solo aviso, y los topes de la web aparte, como en producción. Solo con FIRESTORE_EMULATOR_HOST (en CI).
 */
@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
class SharedBusinessBudgetFirestoreTest extends SharedBusinessBudgetTest {

    private static final Firestore FIRESTORE = FirestoreOptions.getDefaultInstance().toBuilder()
            .setProjectId("asistente-test")
            .build()
            .getService();

    @AfterAll
    static void close() throws Exception {
        FIRESTORE.close();
    }

    @Override
    BusinessId businessId() {
        return new BusinessId("nora-" + UUID.randomUUID().toString().substring(0, 8));
    }

    @Override
    UsageRepository usage(Clock clock) {
        return new FirestoreUsageRepository(FIRESTORE, clock);
    }
}
