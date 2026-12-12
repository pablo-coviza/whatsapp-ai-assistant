package com.pablocoviza.assistant.driving.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.QueryDocumentSnapshot;
import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.support.FakeAiProvider;
import com.pablocoviza.assistant.support.SameThreadExecutorService;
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
 * La pausa del negocio de punta a punta con el cableado real de assistant.storage.type=firestore (emulador):
 * los mismos escenarios y, además, que en Firestore no queda ni el teléfono, ni el wamid, ni el texto del eco.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "assistant.storage.type=firestore",
        "assistant.storage.firestore.project=asistente-test"})
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
class BusinessReplyPauseFirestoreIntegrationTest extends BusinessReplyPauseScenarios {

    @Autowired
    private Firestore firestore;

    @Test
    void firestoreGuardaLaPausaSinTelefonoNiWamidNiTexto() throws Exception {
        String phone = newPhone();
        String echoWamid = "wamid.ECO.HBgL" + UUID.randomUUID().toString().replace("-", "");

        deliver(echo(phone, echoWamid, Instant.now())).andExpect(status().isOk());
        deliver(message(phone, "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());
        assertThat(sentMessages).isEmpty();

        StringBuilder stored = new StringBuilder();
        for (CollectionReference collection : firestore.listCollections()) {
            for (QueryDocumentSnapshot doc : collection.get().get().getDocuments()) {
                stored.append(doc.getReference().getPath()).append(' ').append(doc.getData()).append('\n');
            }
        }
        assertThat(stored.toString()).contains("contact_pauses/estudio-nora_", "contact_salts/")
                .doesNotContain(phone, echoWamid, "Te esperamos", "limpieza facial");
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
