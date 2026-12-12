package com.pablocoviza.assistant.driving.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.QueryDocumentSnapshot;
import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.application.service.Pseudonymizer;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.support.FakeAiProvider;
import com.pablocoviza.assistant.support.SameThreadExecutorService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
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
 * La demo por contacto de punta a punta con el cableado real de assistant.storage.type=firestore (emulador): los mismos
 * escenarios y, además, lo que queda en Firestore: el vínculo con su caducidad, el perfil sin ella, y ningún teléfono.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "assistant.storage.type=firestore",
        "assistant.storage.firestore.project=asistente-test"})
@ActiveProfiles({"test", "demo"})
@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
class DemoFirestoreIntegrationTest extends DemoScenarios {

    @Autowired
    private Firestore firestore;

    @Autowired
    private Pseudonymizer pseudonymizer;

    @Autowired
    private Clock clock;

    @Test
    void firestoreGuardaElVinculoConCaducidadYSinTelefono() throws Exception {
        Instant before = Instant.now().minusSeconds(2);
        // El total del mes de las demos de Barbería Norte: el emulador es compartido, así que cuenta lo que suma esta prueba.
        DocumentReference demosMonth = firestore.collection("usage_business_monthly")
                .document("barberia-norte_demos_" + YearMonth.now(clock));
        long demosRepliesBefore = repliesIn(demosMonth.get().get());

        deliver(message(phone, wamid(), "DEMO-peluqueria-lola"));
        deliver(message(phone, wamid(), "¿Cuánto cuesta un corte de mujer?"));

        String pseudonym = pseudonymizer.pseudonymOf(new BusinessId("barberia-norte"), new ContactId(phone)).value();
        DocumentSnapshot link = firestore.collection("demo_links").document("barberia-norte_" + pseudonym).get().get();
        assertThat(link.getData()).containsOnlyKeys("demo", "until", "expireAt");
        assertThat(link.getString("demo")).isEqualTo("peluqueria-lola");
        Instant until = Instant.ofEpochSecond(link.getTimestamp("until").getSeconds());
        assertThat(until).isBetween(before.plus(Duration.ofDays(7)), Instant.now().plus(Duration.ofDays(7)).plusSeconds(2));
        assertThat(link.getTimestamp("expireAt")).as("la política de TTL borra el vínculo al acabar").isEqualTo(link.getTimestamp("until"));

        DocumentSnapshot profile = firestore.collection("demo_profiles").document("peluqueria-lola").get().get();
        assertThat(profile.getData()).as("Firestore no borra el perfil: caduca en la app, desde updatedAt")
                .containsOnlyKeys("ficha", "version", "updatedAt");

        // Las dos respuestas de la demo cuentan también en el total de las demos del número, con su caducidad.
        DocumentSnapshot demos = demosMonth.get().get();
        assertThat(repliesIn(demos)).isEqualTo(demosRepliesBefore + 2);
        assertThat(demos.getData()).containsOnlyKeys("replies", "aiCostMicros", "expireAt");

        // El estado de la conversación va por el negocio virtual, con el seudónimo derivado de su clave.
        String inDemo = pseudonymizer.pseudonymOf(new BusinessId(LOLA_BUSINESS), new ContactId(phone)).value();
        assertThat(inDemo).isNotEqualTo(pseudonym);
        assertThat(firestore.collection("contact_activity").document(LOLA_BUSINESS + "_" + inDemo).get().get().exists()).isTrue();

        StringBuilder stored = new StringBuilder();
        for (CollectionReference collection : firestore.listCollections()) {
            for (QueryDocumentSnapshot doc : collection.get().get().getDocuments()) {
                stored.append(doc.getReference().getPath()).append(' ').append(doc.getData()).append('\n');
            }
        }
        assertThat(stored.toString()).contains("demo_links/barberia-norte_", "demo_profiles/peluqueria-lola")
                .doesNotContain(phone);
    }

    private static long repliesIn(DocumentSnapshot doc) {
        Long replies = doc.getLong("replies");
        return replies == null ? 0 : replies;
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
