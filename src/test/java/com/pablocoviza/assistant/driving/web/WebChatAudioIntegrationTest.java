package com.pablocoviza.assistant.driving.web;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.driven.gcp.GoogleAccessTokens;
import com.pablocoviza.assistant.support.FakeAiProvider;
import com.pablocoviza.assistant.support.StubHttpServer;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * El micrófono del chat de la web de Pablo, por HTTP y con un Google de pruebas: de la petición del navegador a la
 * llamada a Chirp 3 y la respuesta. El chat de Lola (application-chats.yml) no lleva el audio encendido.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "assistant.web-chats.pablo-coviza.enabled=true",
        "assistant.web-chats.pablo-coviza.audio.enabled=true",
        "assistant.web-chats.pablo-coviza.audio.max-bytes=3000",
        "assistant.web-chats.pablo-coviza.audio.max-per-conversation-per-day=2",
        "assistant.web-chats.pablo-coviza.audio.max-per-day=1000000",
        "assistant.voice.transcription.project=acme-prueba"})
@ActiveProfiles({"test", "chats"})
class WebChatAudioIntegrationTest {

    private static final String WEB = "https://pablocoviza.com";
    private static final String MARK = "MARCA-DEL-TEXTO";
    private static final String HEARD = """
            {"results": [{"alternatives": [{"transcript": "How much is it %s"}], "languageCode": "en-US"}],
             "metadata": {"totalBilledDuration": "4s"}}
            """.formatted(MARK);
    private static final StubHttpServer GOOGLE = new StubHttpServer();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    private int port;

    private final HttpClient http = HttpClient.newHttpClient();
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    private final String ip = "203.0.113." + ThreadLocalRandom.current().nextInt(1, 255) + "."
            + UUID.randomUUID().toString().substring(0, 4);

    @DynamicPropertySource
    static void google(DynamicPropertyRegistry registry) {
        registry.add("assistant.voice.transcription.base-url", GOOGLE::baseUrl);
    }

    @AfterAll
    static void stopGoogle() {
        GOOGLE.close();
    }

    @BeforeEach
    void captureLogs() {
        GOOGLE.respond(200, HEARD);
        appender.start();
        root.addAppender(appender);
    }

    @AfterEach
    void releaseLogs() {
        root.detachAppender(appender);
    }

    @Test
    void devuelveElTextoDelAudioYLoPideEnEspanolYEnIngles() throws Exception {
        byte[] audio = "audio-de-prueba-MARCA-DEL-AUDIO".getBytes(StandardCharsets.US_ASCII);
        UUID conversation = UUID.randomUUID();

        HttpResponse<String> response = post("/web/chat-audio", body(conversation, audio, "audio/webm;codecs=opus", 4200), WEB);

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode reply = JSON.readTree(response.body());
        assertThat(reply.path("texto").asString()).isEqualTo("How much is it " + MARK);
        assertThat(reply.path("tipo").asString()).isEqualTo("ok");
        assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).hasValue(WEB);
        JsonNode sent = JSON.readTree(GOOGLE.lastBody());
        assertThat(GOOGLE.lastPath()).contains("/projects/acme-prueba/locations/eu/");
        assertThat(sent.at("/config/languageCodes").valueStream().map(JsonNode::asString).toList())
                .as("los idiomas del chat de la web, no los de las notas de voz de WhatsApp").containsExactly("es-ES", "en-US");
        assertThat(sent.at("/content").asString()).isEqualTo(Base64.getEncoder().encodeToString(audio));
        // Ni lo que se dijo, ni el audio, ni la IP, ni la conversación quedan en un log.
        String logs = String.join("\n", appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
        assertThat(logs).contains("\"evento\":\"transcripcion\"", "\"canal\":\"web\"", "\"schema_version\":2")
                .doesNotContain(MARK, "MARCA-DEL-AUDIO", ip, conversation.toString(),
                        Base64.getEncoder().encodeToString(audio));
    }

    @Test
    void elMismoChatContestaConSuId() throws Exception {
        HttpResponse<String> response = post("/web/chat-audio/pablo-coviza",
                body(UUID.randomUUID(), new byte[40], "audio/mp4", 2000), WEB);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(response.body()).path("tipo").asString()).isEqualTo("ok");
    }

    @Test
    void alPasarElTopeDeLaConversacionContesta429SinLlamarAGoogle() throws Exception {
        UUID conversation = UUID.randomUUID();
        post("/web/chat-audio", body(conversation, new byte[40], "audio/webm", 2000), WEB);
        post("/web/chat-audio", body(conversation, new byte[40], "audio/webm", 2000), WEB);
        int before = GOOGLE.requests();

        HttpResponse<String> third = post("/web/chat-audio", body(conversation, new byte[40], "audio/webm", 2000), WEB);

        assertThat(third.statusCode()).isEqualTo(429);
        assertThat(JSON.readTree(third.body()).path("tipo").asString()).isEqualTo("limite");
        assertThat(GOOGLE.requests()).isEqualTo(before);
    }

    @Test
    void siGoogleFallaContesta503() throws Exception {
        GOOGLE.respond(400, "{\"error\": {\"message\": \"no\"}}");

        HttpResponse<String> response = post("/web/chat-audio", body(UUID.randomUUID(), new byte[40], "audio/webm", 2000), WEB);

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(JSON.readTree(response.body()).path("tipo").asString()).isEqualTo("fallo");
    }

    @Test
    void rechazaLoQueNoValeAntesDeGastarNada() throws Exception {
        int before = GOOGLE.requests();
        UUID conversation = UUID.randomUUID();

        assertThat(post("/web/chat-audio", "esto no es json", WEB).statusCode()).isEqualTo(400);
        assertThat(post("/web/chat-audio", "{\"conversacion\":\"no-es-un-uuid\",\"audio\":\"QUJD\",\"tipo\":\"audio/webm\","
                + "\"duracion_ms\":1000}", WEB).statusCode()).isEqualTo(400);
        assertThat(post("/web/chat-audio", "{\"conversacion\":\"%s\",\"audio\":\"no es base64\",\"tipo\":\"audio/webm\","
                .formatted(conversation) + "\"duracion_ms\":1000}", WEB).statusCode()).isEqualTo(400);
        assertThat(post("/web/chat-audio", "{\"conversacion\":\"%s\",\"audio\":\"QUJD\",\"tipo\":\"audio/webm\"}"
                .formatted(conversation), WEB).statusCode()).as("sin duración").isEqualTo(400);
        assertThat(post("/web/chat-audio", body(conversation, new byte[40], "audio/webm\\r\\nX: y", 1000), WEB).statusCode())
                .as("un tipo que no es un tipo").isEqualTo(400);
        // Un tipo que no es audio, un audio demasiado largo y uno que pesa más de lo que admite el chat.
        HttpResponse<String> video = post("/web/chat-audio", body(conversation, new byte[40], "video/webm", 1000), WEB);
        assertThat(video.statusCode()).isEqualTo(415);
        assertThat(JSON.readTree(video.body()).path("tipo").asString()).isEqualTo("formato");
        HttpResponse<String> longAudio = post("/web/chat-audio", body(conversation, new byte[40], "audio/webm", 30_001), WEB);
        assertThat(longAudio.statusCode()).isEqualTo(413);
        assertThat(JSON.readTree(longAudio.body()).path("tipo").asString()).isEqualTo("largo");
        assertThat(post("/web/chat-audio", body(conversation, new byte[3001], "audio/webm", 1000), WEB).statusCode())
                .isEqualTo(413);
        assertThat(post("/web/chat-audio", body(conversation, new byte[20_000], "audio/webm", 1000), WEB).statusCode())
                .as("un cuerpo que ni se lee entero").isEqualTo(413);

        assertThat(GOOGLE.requests()).isEqualTo(before);
        // Nada de eso ha gastado el cupo de la conversación (2): sigue pudiendo mandar dos audios.
        assertThat(post("/web/chat-audio", body(conversation, new byte[40], "audio/webm", 1000), WEB).statusCode()).isEqualTo(200);
        assertThat(post("/web/chat-audio", body(conversation, new byte[40], "audio/webm", 1000), WEB).statusCode()).isEqualTo(200);
    }

    @Test
    void unChatSinElAudioEncendidoOQueNoExisteDa404() throws Exception {
        String body = body(UUID.randomUUID(), new byte[40], "audio/webm", 1000);

        assertThat(post("/web/chat-audio/peluqueria-lola", body, "https://peluquerialola.example").statusCode()).isEqualTo(404);
        assertThat(post("/web/chat-audio/no-existe", body, WEB).statusCode()).isEqualTo(404);
        assertThat(post("/web/chat-audio/NO%20VALE", body, WEB).statusCode()).isEqualTo(404);
    }

    @Test
    void soloLaWebDelChatPuedeLlamarDesdeElNavegador() throws Exception {
        String body = body(UUID.randomUUID(), new byte[40], "audio/webm", 1000);

        assertThat(post("/web/chat-audio", body, "https://otra-web.example").statusCode()).isEqualTo(403);
        HttpResponse<String> preflight = preflight("/web/chat-audio", WEB);
        assertThat(preflight.statusCode()).isEqualTo(200);
        assertThat(preflight.headers().firstValue("Access-Control-Allow-Origin")).hasValue(WEB);
        assertThat(preflight.headers().firstValue("Access-Control-Allow-Methods")).hasValue("POST");
        assertThat(preflight("/web/chat-audio/pablo-coviza", WEB).statusCode()).isEqualTo(200);
        assertThat(preflight("/web/chat-audio", "https://otra-web.example").statusCode()).isEqualTo(403);
        assertThat(preflight("/web/chat-audio/peluqueria-lola", "https://peluquerialola.example").headers()
                .firstValue("Access-Control-Allow-Origin")).as("sin el audio encendido no hay CORS para esa ruta").isEmpty();
    }

    private static String body(UUID conversation, byte[] audio, String type, long durationMs) {
        return "{\"conversacion\":\"%s\",\"audio\":\"%s\",\"tipo\":\"%s\",\"duracion_ms\":%d}".formatted(conversation,
                Base64.getEncoder().encodeToString(audio), type, durationMs);
    }

    private HttpResponse<String> post(String path, String body, String origin) throws IOException, InterruptedException {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .header("Origin", origin)
                .header("X-Forwarded-For", "198.51.100.200, " + ip)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> preflight(String path, String origin) throws IOException, InterruptedException {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Origin", origin)
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "content-type")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .build(), HttpResponse.BodyHandlers.ofString());
    }

    @TestConfiguration
    static class TestBeans {

        @Bean
        List<AiProvider> aiProviders() {
            return List.of(new FakeAiProvider("claude-vertex"), new FakeAiProvider("gemini-vertex"));
        }

        @Bean
        GoogleAccessTokens googleAccessTokens() {
            return () -> "token-de-prueba";
        }
    }
}
