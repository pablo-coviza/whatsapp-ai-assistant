package com.pablocoviza.assistant.driving.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.QueryDocumentSnapshot;
import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.support.FakeAiProvider;
import com.pablocoviza.assistant.support.SameThreadExecutorService;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * El mismo recorrido de punta a punta, pero con los contadores en el emulador
 * de Firestore: comprueba el cableado real de assistant.storage.type=firestore.
 * Solo se ejecuta con FIRESTORE_EMULATOR_HOST (en CI).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "assistant.storage.type=firestore",
        "assistant.storage.firestore.project=asistente-test"})
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
class WhatsAppWebhookFirestoreIntegrationTest {

    private static final String VERIFY_TOKEN = "token-de-verificacion-de-prueba";
    private static final String APP_SECRET = "secreto-de-prueba";

    @Autowired
    private WhatsAppWebhookController controller;

    @Autowired
    private List<String> sentMessages;

    @Autowired
    private Firestore firestore;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        sentMessages.clear();
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test
    void devuelveElChallengeConElTokenCorrecto() throws Exception {
        mvc.perform(get("/webhook/whatsapp")
                        .param("hub.mode", "subscribe")
                        .param("hub.verify_token", VERIFY_TOKEN)
                        .param("hub.challenge", "1158201444"))
                .andExpect(status().isOk())
                .andExpect(content().string("1158201444"));
    }

    @Test
    void rechazaLaVerificacionConOtroToken() throws Exception {
        mvc.perform(get("/webhook/whatsapp")
                        .param("hub.mode", "subscribe")
                        .param("hub.verify_token", "otro")
                        .param("hub.challenge", "1158201444"))
                .andExpect(status().isForbidden());
    }

    @Test
    void rechazaUnWebhookSinFirmaValida() throws Exception {
        mvc.perform(post("/webhook/whatsapp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload("wamid.sinfirma"))
                        .header("X-Hub-Signature-256", "sha256=00"))
                .andExpect(status().isUnauthorized());

        assertThat(sentMessages).isEmpty();
    }

    @Test
    void contestaUnMensajeFirmadoYNoRepiteSiMetaLoReenvia() throws Exception {
        byte[] body = payload("wamid." + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);

        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/webhook/whatsapp")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body)
                            .header("X-Hub-Signature-256", sign(body)))
                    .andExpect(status().isOk());
        }

        assertThat(sentMessages).singleElement().asString().endsWith("respuesta de claude-vertex");
    }

    /** Ni el teléfono ni el wamid (que lo lleva en base64) en ids ni campos de ningún documento. */
    @Test
    void firestoreNoGuardaTelefonosNiWamid() throws Exception {
        String phone = "3469" + (1_000_000 + new Random().nextInt(9_000_000));
        String wamid = "wamid.HBgL" + Base64.getEncoder().withoutPadding().encodeToString(phone.getBytes(StandardCharsets.UTF_8))
                + "FQIAEhgg" + UUID.randomUUID().toString().replace("-", "");
        byte[] body = payload(wamid).replace("34600000001", phone).getBytes(StandardCharsets.UTF_8);

        mvc.perform(post("/webhook/whatsapp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .header("X-Hub-Signature-256", sign(body)))
                .andExpect(status().isOk());
        assertThat(sentMessages).hasSize(1);

        StringBuilder stored = new StringBuilder();
        for (CollectionReference collection : firestore.listCollections()) {
            for (QueryDocumentSnapshot doc : collection.get().get().getDocuments()) {
                stored.append(doc.getReference().getPath()).append(' ').append(doc.getData()).append('\n');
            }
        }
        assertThat(stored.toString()).contains("contact_salts/", "processed_messages/v1:")
                .doesNotContain(phone, wamid, wamid.substring("wamid.".length(), 30));
    }

    @Test
    void unJsonFirmadoPeroIlegibleDevuelve200() throws Exception {
        byte[] body = "{no es json".getBytes(StandardCharsets.UTF_8);

        mvc.perform(post("/webhook/whatsapp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .header("X-Hub-Signature-256", sign(body)))
                .andExpect(status().isOk());
    }

    private static String sign(byte[] body) {
        return "sha256=" + HexFormat.of().formatHex(new WebhookSignatureVerifier(APP_SECRET).hmac(body));
    }

    private static String payload(String messageId) {
        return payload(messageId, Instant.now());
    }

    private static String payload(String messageId, Instant sentAt) {
        return """
                {
                  "object": "whatsapp_business_account",
                  "entry": [{
                    "id": "100000000000999",
                    "changes": [{
                      "field": "messages",
                      "value": {
                        "messaging_product": "whatsapp",
                        "metadata": {"display_phone_number": "34960000000", "phone_number_id": "1234567890"},
                        "contacts": [{"profile": {"name": "Lucía"}, "wa_id": "34600000001"}],
                        "messages": [{
                          "from": "34600000001",
                          "id": "%s",
                          "timestamp": "%s",
                          "type": "text",
                          "text": {"body": "¿Cuánto cuesta una limpieza facial?"}
                        }]
                      }
                    }]
                  }]
                }
                """.formatted(messageId, sentAt.getEpochSecond());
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
            return (business, to, text) -> {
                sentMessages.add(text);
                return Optional.empty();
            };
        }

        /** Síncrono para poder comprobar el envío sin esperas. */
        @Bean(destroyMethod = "close")
        ExecutorService attendExecutor() {
            return new SameThreadExecutorService();
        }
    }
}
