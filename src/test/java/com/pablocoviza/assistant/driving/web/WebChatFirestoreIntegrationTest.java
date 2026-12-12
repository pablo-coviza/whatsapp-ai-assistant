package com.pablocoviza.assistant.driving.web;

import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.support.FakeAiProvider;
import java.util.List;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.ActiveProfiles;

/**
 * Los chats de la web con los contadores en el emulador de Firestore: comprueba el cableado real de las cuotas,
 * también que lo de un chat no gasta el cupo de otro.
 * Solo se ejecuta con FIRESTORE_EMULATOR_HOST (en CI).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "assistant.storage.type=firestore",
        "assistant.storage.firestore.project=asistente-test",
        "assistant.web-chats.pablo-coviza.enabled=true",
        "assistant.web-chats.pablo-coviza.max-messages-per-ip-per-day=3",
        "assistant.web-chats.pablo-coviza.max-messages-per-day=1000000"})
@ActiveProfiles({"test", "chats"})
@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
class WebChatFirestoreIntegrationTest extends WebChatScenarios {

    @TestConfiguration
    static class TestBeans {

        @Bean
        FakeAiProvider claude() {
            return new FakeAiProvider("claude-vertex");
        }

        @Bean
        List<AiProvider> aiProviders(FakeAiProvider claude) {
            return List.of(claude, new FakeAiProvider("gemini-vertex"));
        }
    }
}
