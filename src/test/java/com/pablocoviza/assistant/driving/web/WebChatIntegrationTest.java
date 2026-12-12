package com.pablocoviza.assistant.driving.web;

import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.support.FakeAiProvider;
import java.util.List;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.ActiveProfiles;

/** Los chats de la web (el de Pablo y el de un cliente) con los contadores en memoria. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "assistant.web-chats.pablo-coviza.enabled=true",
        "assistant.web-chats.pablo-coviza.max-messages-per-ip-per-day=3",
        "assistant.web-chats.pablo-coviza.max-messages-per-day=1000000"})
@ActiveProfiles({"test", "chats"})
class WebChatIntegrationTest extends WebChatScenarios {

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
