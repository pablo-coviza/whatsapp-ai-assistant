package com.pablocoviza.assistant.driving.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.QueryDocumentSnapshot;
import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.support.FakeAiProvider;
import com.pablocoviza.assistant.support.SameThreadExecutorService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.ActiveProfiles;

/**
 * La desconexión del número de punta a punta con el cableado real de assistant.storage.type=firestore (emulador): los
 * mismos escenarios y, además, que en Firestore queda el documento con su caducidad y sin teléfono ni id de la cuenta.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "assistant.storage.type=firestore",
        "assistant.storage.firestore.project=asistente-test"})
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
class AccountUpdateFirestoreIntegrationTest extends AccountUpdateScenarios {

    @Autowired
    private Firestore firestore;

    @Test
    void firestoreGuardaLaDesconexionConCaducidadYSinTelefonoNiIdDeLaCuenta() throws Exception {
        Instant before = Instant.now().minusSeconds(2);

        deliver(partnerRemoved()).andExpect(status().isOk());
        deliver(message(newPhone(), "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());
        assertThat(sentMessages).isEmpty();

        DocumentSnapshot doc = firestore.collection("account_disconnections").document(NORA.value()).get().get();
        assertThat(doc.getData()).containsOnlyKeys("tipo", "motivo", "iniciadoPor", "at", "lastEventAt", "expireAt");
        assertThat(doc.getString("tipo")).isEqualTo("PARTNER_REMOVED");
        assertThat(doc.getString("motivo")).isEqualTo("ACCOUNT_DISCONNECTED");
        assertThat(doc.getString("iniciadoPor")).isEqualTo("USER");
        Instant at = Instant.ofEpochSecond(doc.getTimestamp("at").getSeconds());
        assertThat(at).isBetween(before, Instant.now().plusSeconds(2));
        assertThat(doc.getTimestamp("expireAt").getSeconds()).isEqualTo(at.plus(Duration.ofDays(90)).getEpochSecond());

        StringBuilder stored = new StringBuilder();
        for (CollectionReference collection : firestore.listCollections()) {
            for (QueryDocumentSnapshot each : collection.get().get().getDocuments()) {
                stored.append(each.getReference().getPath()).append(' ').append(each.getData()).append('\n');
            }
        }
        assertThat(stored.toString()).contains("account_disconnections/estudio-nora")
                .doesNotContain(ACCOUNT_PHONE, "677777777", WABA);
    }

    @TestConfiguration
    static class TestBeans {

        @Bean
        List<String> sentMessages() {
            return new CopyOnWriteArrayList<>();
        }

        @Bean
        List<AiProvider> aiProviders() {
            return List.of(new FakeAiProvider("claude-vertex"), new FakeAiProvider("gemini-vertex"));
        }

        @Bean
        WhatsAppSender whatsAppSender(List<String> sentMessages) {
            return WebhookTestSender.into(sentMessages);
        }

        @Bean(destroyMethod = "close")
        ExecutorService attendExecutor() {
            return new SameThreadExecutorService();
        }
    }
}
