package com.pablocoviza.assistant.driving.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.support.FakeAiProvider;
import com.pablocoviza.assistant.support.SameThreadExecutorService;
import java.nio.charset.StandardCharsets;
import jakarta.servlet.ServletInputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * Arranca la aplicación entera con la configuración de test (proveedores de IA
 * falsos, envío a una lista) y prueba el webhook de punta a punta.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("test")
class WhatsAppWebhookIntegrationTest {

    private static final String VERIFY_TOKEN = "token-de-verificacion-de-prueba";
    private static final String APP_SECRET = "secreto-de-prueba";

    @Autowired
    private WhatsAppWebhookController controller;

    @Autowired
    private List<String> sentMessages;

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
        byte[] body = payload("wamid.HBgLMzQ2MDAwMDAwMDE").getBytes(StandardCharsets.UTF_8);

        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/webhook/whatsapp")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body)
                            .header("X-Hub-Signature-256", sign(body)))
                    .andExpect(status().isOk());
        }

        assertThat(sentMessages).singleElement().asString().endsWith("respuesta de claude-vertex");
    }

    @Test
    void sinCabeceraDeFirmaDevuelve401SinLeerElCuerpo() throws Exception {
        MockHttpServletRequest request = requestThatMustNotBeRead(1024);

        assertThat(controller.receive(request, null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(controller.receive(request, "md5=abc").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void unContentLengthPorEncimaDelTopeDevuelve413SinLeerElCuerpo() throws Exception {
        MockHttpServletRequest request = requestThatMustNotBeRead(WhatsAppWebhookController.MAX_BODY_BYTES + 1);

        assertThat(controller.receive(request, "sha256=00").getStatusCode()).isEqualTo(HttpStatus.CONTENT_TOO_LARGE);
    }

    @Test
    void unCuerpoSinContentLengthPorEncimaDelTopeDevuelve413() throws Exception {
        byte[] body = new byte[WhatsAppWebhookController.MAX_BODY_BYTES + 1];
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/webhook/whatsapp") {
            @Override
            public long getContentLengthLong() {
                return -1;
            }
        };
        request.setContent(body);

        assertThat(controller.receive(request, sign(body)).getStatusCode()).isEqualTo(HttpStatus.CONTENT_TOO_LARGE);
    }

    @Test
    void contestaUnWebhookFirmadoDeJustoElTope() throws Exception {
        byte[] json = payload("wamid.tope").getBytes(StandardCharsets.UTF_8);
        byte[] body = Arrays.copyOf(json, WhatsAppWebhookController.MAX_BODY_BYTES);
        Arrays.fill(body, json.length, body.length, (byte) ' ');
        assertThat(body).hasSize(WhatsAppWebhookController.MAX_BODY_BYTES);

        mvc.perform(post("/webhook/whatsapp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .header("X-Hub-Signature-256", sign(body)))
                .andExpect(status().isOk());

        assertThat(sentMessages).singleElement().asString().endsWith("respuesta de claude-vertex");
    }

    @Test
    void noContestaUnMensajeQueLlegaFueraDeLaVentanaDe24Horas() throws Exception {
        byte[] body = payload("wamid.viejo", Instant.now().minus(Duration.ofHours(24))).getBytes(StandardCharsets.UTF_8);

        mvc.perform(post("/webhook/whatsapp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .header("X-Hub-Signature-256", sign(body)))
                .andExpect(status().isOk());

        assertThat(sentMessages).isEmpty();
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

    /**
     * Con la voz apagada (como está por defecto) el error 131052 no cambia nada: con remitente, la respuesta de hoy a lo
     * que no es texto; sin remitente, ni respuesta ni evento (docs/voz/03-diseno.md, 3.3).
     */
    @Test
    void conLaVozApagadaUnMedioQueMetaNoPudoDescargarSigueComoHoy() throws Exception {
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        ch.qos.logback.classic.Logger eventLog =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger("asistente.eventos");
        appender.start();
        eventLog.addAppender(appender);
        try {
            for (String value : List.of(
                    "\"messages\": [{\"from\": \"34600000077\", \"id\": \"wamid.medio-fallido\", \"timestamp\": \"%d\","
                            .formatted(Instant.now().getEpochSecond())
                            + " \"type\": \"image\", \"errors\": [{\"code\": 131052}]}]",
                    "\"errors\": [{\"code\": 131052}]")) {
                byte[] body = """
                        {"object": "whatsapp_business_account", "entry": [{"id": "100000000000999", "changes": [{
                          "field": "messages", "value": {"messaging_product": "whatsapp",
                          "metadata": {"display_phone_number": "34960000000", "phone_number_id": "1234567890"}, %s}}]}]}
                        """.formatted(value).getBytes(StandardCharsets.UTF_8);
                mvc.perform(post("/webhook/whatsapp")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body)
                                .header("X-Hub-Signature-256", sign(body)))
                        .andExpect(status().isOk());
            }
        } finally {
            eventLog.detachAppender(appender);
        }

        assertThat(sentMessages).containsExactly("Solo sé leer mensajes escritos. ¿Me lo escribes? Te contesto al momento.");
        List<String> events = appender.list.stream().map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage).toList();
        assertThat(events).noneMatch(line -> line.contains("medio_fallido"));
        assertThat(events).filteredOn(line -> line.startsWith("{\"evento\":\"atencion\"")).singleElement().asString()
                .contains("\"schema_version\":1,", "\"motivo\":\"tipo_no_soportado\"");
    }

    /** Petición cuyo cuerpo no se puede leer: si el controlador lo intenta, el test falla. */
    private static MockHttpServletRequest requestThatMustNotBeRead(int contentLength) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/webhook/whatsapp") {
            @Override
            public ServletInputStream getInputStream() {
                throw new AssertionError("No debía leer el cuerpo");
            }

            @Override
            public long getContentLengthLong() {
                return contentLength;
            }
        };
        return request;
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
