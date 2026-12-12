package com.pablocoviza.assistant.driving.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.QueryDocumentSnapshot;
import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.support.FakeAiProvider;
import com.pablocoviza.assistant.support.SameThreadExecutorService;
import java.util.List;
import java.util.concurrent.ExecutorService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.ActiveProfiles;

/**
 * La cita de punta a punta con la agenda de pruebas y las propuestas en el emulador de Firestore: el
 * cableado real de staging. Solo se ejecuta con FIRESTORE_EMULATOR_HOST (en CI).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "assistant.storage.type=firestore",
        "assistant.storage.firestore.project=asistente-test"})
@ActiveProfiles({"test", "agenda"})
@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
class BookingWebhookFirestoreIntegrationTest extends BookingWebhookScenarios {

    @Autowired
    private Firestore firestore;

    /** Tras reservar, cambiar y cancelar: ni el teléfono ni el wamid en ningún documento de la base. */
    @Test
    void firestoreNoGuardaElTelefonoNiElWamid() throws Exception {
        reservaCambiaYCancelaSinPasarPorLaIa();

        StringBuilder stored = new StringBuilder();
        for (CollectionReference collection : firestore.listCollections()) {
            for (QueryDocumentSnapshot doc : collection.get().get().getDocuments()) {
                stored.append(doc.getReference().getPath()).append(' ').append(doc.getData()).append('\n');
            }
        }
        assertThat(stored.toString()).contains("agenda_appointments/", "agenda_days/", "agenda_proposals/",
                "agenda_latest_proposal/").doesNotContain(phone);
        wamids().lines().forEach(wamid -> assertThat(stored.toString()).doesNotContain(wamid, wamid.substring(6, 30)));
    }

    @TestConfiguration
    static class TestBeans {

        @Bean
        List<Sent> sent() {
            return sentList();
        }

        @Bean
        FakeAiProvider claude() {
            return new FakeAiProvider("claude-vertex");
        }

        @Bean
        List<AiProvider> aiProviders(FakeAiProvider claude) {
            return List.of(claude, new FakeAiProvider("gemini-vertex"));
        }

        @Bean
        WhatsAppSender whatsAppSender(List<Sent> sent) {
            return recordingSender(sent);
        }

        @Bean(destroyMethod = "close")
        ExecutorService attendExecutor() {
            return new SameThreadExecutorService();
        }
    }
}
