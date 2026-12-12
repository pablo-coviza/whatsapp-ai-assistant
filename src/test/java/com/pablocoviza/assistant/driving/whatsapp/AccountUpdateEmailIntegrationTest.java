package com.pablocoviza.assistant.driving.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pablocoviza.assistant.application.port.out.AccountDisconnectionRepository;
import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.support.FakeAiProvider;
import com.pablocoviza.assistant.support.SameThreadExecutorService;
import com.pablocoviza.assistant.support.StubHttpServer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * La desconexión y la reconexión de punta a punta con el correo encendido: el webhook firmado, tal como lo manda Meta,
 * acaba en un correo a Pablo y otro al negocio, enviados con el cliente real de Scaleway contra un servidor local. Es
 * lo que no pasó el 22/11/2026: el PARTNER_REMOVED real quedó como «cuenta sin negocio» y el negocio no supo nada.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "assistant.email.enabled=true",
        "assistant.email.project-id=proyecto-de-prueba",
        "assistant.email.secret-key=clave-de-prueba",
        "assistant.email.from-address=avisos@avisos.example.com",
        "assistant.email.operator-address=operador@example.com",
        "assistant.businesses[0].id=estudio-nora",
        "assistant.businesses[0].name=Estudio Nora",
        "assistant.businesses[0].phone-number-id=1234567890",
        "assistant.businesses[0].waba-id=100000000000999",
        "assistant.businesses[0].fallback-reply=Ahora mismo no puedo contestarte, te escribimos en un rato.",
        "assistant.businesses[0].instructions=Eres el asistente de Estudio Nora.",
        "assistant.businesses[0].owner-email=negocio@example.com",
        "assistant.businesses[0].whatsapp-app=true"})
@ActiveProfiles("test")
class AccountUpdateEmailIntegrationTest {

    private static final StubHttpServer SCALEWAY = new StubHttpServer();
    private static final BusinessId NORA = new BusinessId("estudio-nora");

    @DynamicPropertySource
    static void scaleway(DynamicPropertyRegistry registry) {
        registry.add("assistant.email.api-base-url", SCALEWAY::baseUrl);
    }

    @AfterAll
    static void stopServer() {
        SCALEWAY.close();
    }

    @Autowired
    private WhatsAppWebhookController controller;

    @Autowired
    private AccountDisconnectionRepository disconnections;

    @Test
    void elPartnerRemovedDeMetaAvisaPorCorreoAPabloYAlNegocioYLaReconexionAPablo() throws Exception {
        deliver(AccountUpdateScenarios.META_PARTNER_REMOVED);

        assertThat(disconnections.find(NORA)).isPresent();
        List<String> afterRemoved = emails();
        assertThat(afterRemoved).hasSize(2);
        assertThat(afterRemoved).filteredOn(body -> body.contains("\"to\":[{\"email\":\"operador@example.com\"}]"))
                .singleElement().asString()
                .contains("\"subject\":\"El WhatsApp de Estudio Nora se ha desconectado\"")
                .contains("WhatsApp ha desconectado el número del negocio de la plataforma", "ya no contesta");
        assertThat(afterRemoved).filteredOn(body -> body.contains("\"to\":[{\"email\":\"negocio@example.com\"}]"))
                .singleElement().asString()
                .contains("\"subject\":\"Tu WhatsApp se ha desconectado del asistente\"")
                .contains("\"name\":\"Asistente de Estudio Nora\"");

        // La reconexión, como la manda Meta: la cuenta en entry.id, con el teléfono del negocio y sin waba_info.
        deliver("""
                {"entry":[{"id":"100000000000999","time":%d,"changes":[{"value":{"phone_number":"+34677777777","event":"ACCOUNT_RECONNECTED"},"field":"account_update"}]}],"object":"whatsapp_business_account"}"""
                .formatted(Instant.now().getEpochSecond()));

        assertThat(disconnections.find(NORA)).isEmpty();
        List<String> all = emails();
        assertThat(all).hasSize(3);
        assertThat(all.getLast()).contains("\"to\":[{\"email\":\"operador@example.com\"}]")
                .contains("\"subject\":\"El WhatsApp de Estudio Nora se ha vuelto a conectar\"");
        // Ni las cuentas ni las empresas de Meta ni el teléfono del aviso salen en un correo.
        assertThat(String.join("\n", all)).doesNotContain("100000000000999", "1000000000000003", "1000000000000004",
                "677777777").doesNotContainPattern("\\d{9,}");
    }

    private static List<String> emails() {
        return SCALEWAY.requestsTo("POST", "/emails").stream().map(StubHttpServer.Request::body).toList();
    }

    private void deliver(String json) throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        mvc.perform(post("/webhook/whatsapp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .header("X-Hub-Signature-256", "sha256=" + HexFormat.of().formatHex(
                                new WebhookSignatureVerifier(AccountUpdateScenarios.APP_SECRET).hmac(body))))
                .andExpect(status().isOk());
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
