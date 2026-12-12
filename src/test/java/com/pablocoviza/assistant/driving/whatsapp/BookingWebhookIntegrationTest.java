package com.pablocoviza.assistant.driving.whatsapp;

import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.support.FakeAiProvider;
import com.pablocoviza.assistant.support.SameThreadExecutorService;
import java.util.List;
import java.util.concurrent.ExecutorService;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.ActiveProfiles;

/** La cita de punta a punta con la agenda y las propuestas en memoria. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles({"test", "agenda"})
class BookingWebhookIntegrationTest extends BookingWebhookScenarios {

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
