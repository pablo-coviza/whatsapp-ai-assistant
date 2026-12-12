package com.pablocoviza.assistant.driving.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.port.out.MediaDownloader;
import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.support.EventSchemas;
import com.pablocoviza.assistant.support.FakeAiProvider;
import com.pablocoviza.assistant.support.FakeMediaDownloader;
import com.pablocoviza.assistant.support.FakeTranscription;
import com.pablocoviza.assistant.support.SameThreadExecutorService;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * Las notas de voz de punta a punta por el webhook firmado, con la voz encendida (docs/voz/03-diseno.md). Los
 * eventos se leen del log, como los ve producción, y cada uno se valida contra su esquema.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "assistant.voice.enabled=true", "assistant.voice.businesses=estudio-nora",
        "assistant.voice.transcription.project=acme-prueba"})
@ActiveProfiles("test")
class VoiceWebhookIntegrationTest {

    private static final String APP_SECRET = "secreto-de-prueba";
    private static final String MEDIA_FAILED_REPLY =
            "No he podido abrir lo que me has mandado. ¿Me lo reenvías o me lo escribes?";

    @Autowired
    private WhatsAppWebhookController controller;

    @Autowired
    private List<String> sentMessages;

    @Autowired
    private FakeTranscription transcription;

    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Logger eventLog = (Logger) LoggerFactory.getLogger("asistente.eventos");
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        sentMessages.clear();
        appender.start();
        eventLog.addAppender(appender);
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @AfterEach
    void tearDown() {
        eventLog.detachAppender(appender);
    }

    /** Meta no pudo descargar una imagen (131052): el cliente recibe un texto que vale para cualquier medio. */
    @Test
    void unMedioQueMetaNoPudoDescargarAcabaEnSuRespuestaFija() throws Exception {
        deliver(messages("""
                {"from": "%s", "id": "%s", "timestamp": "%d", "type": "image",
                 "errors": [{"code": 131052, "title": "Media download error", "message": "Media download error",
                             "error_data": {"details": "Failed to download the media from the sender"}}]}
                """.formatted(newPhone(), newWamid(), Instant.now().getEpochSecond())));

        assertThat(sentMessages).containsExactly(MEDIA_FAILED_REPLY);
        assertThat(events("atencion")).singleElement().asString().contains("\"schema_version\":10",
                "\"resultado\":\"fija\",\"motivo\":\"medio_fallido\"", "\"origen\":\"texto\"", "\"coste_voz_usd_micros\":0");
        assertThat(events("whatsapp_envio")).singleElement().asString().contains("\"schema_version\":9",
                "\"motivo\":\"fija_medio_fallido\"", "\"resultado\":\"aceptado\"");
        assertThat(events("mensaje_recibido")).hasSize(1);
        assertThat(events("medio_fallido")).as("con remitente se contesta: no se cuenta aparte").isEmpty();
    }

    /** El mismo error sin remitente, o en los errores del aviso: no hay a quién contestar, solo se cuenta. */
    @Test
    void unMedioFallidoSinRemitenteSoloSeCuenta() throws Exception {
        deliver(messages("""
                {"id": "%s", "timestamp": "%d", "type": "audio", "errors": [{"code": 131052}]}
                """.formatted(newWamid(), Instant.now().getEpochSecond())));
        deliver("""
                {"object": "whatsapp_business_account", "entry": [{"id": "100000000000999", "changes": [{
                  "field": "messages", "value": {"messaging_product": "whatsapp",
                  "metadata": {"display_phone_number": "34960000000", "phone_number_id": "1234567890"},
                  "errors": [{"code": 131052, "title": "Media download error",
                              "error_data": {"details": "Failed to download the media from the sender"}}]}}]}]}
                """);

        assertThat(sentMessages).isEmpty();
        assertThat(events("medio_fallido")).hasSize(2).allSatisfy(line ->
                assertThat(line).contains("\"negocio\":\"estudio-nora\",\"codigo\":131052}"));
        assertThat(events("atencion")).as("no es un mensaje: ni atencion ni mensaje_recibido (I12)").isEmpty();
        assertThat(events("mensaje_recibido")).isEmpty();
    }

    /**
     * Un audio que manda el negocio desde su app llega como eco (smb_message_echoes): pone la pausa con ese cliente y
     * no pasa por la atención, así que nunca se descarga ni se transcribe. La nota de voz que mande después ese
     * cliente se queda sin contestar por la pausa.
     */
    @Test
    void elEcoDeUnAudioDelNegocioPoneLaPausaYNoSeAtiende() throws Exception {
        String customer = newPhone();
        deliver("""
                {"object": "whatsapp_business_account", "entry": [{"id": "100000000000999", "changes": [{
                  "field": "smb_message_echoes", "value": {"messaging_product": "whatsapp",
                  "metadata": {"display_phone_number": "34960000000", "phone_number_id": "1234567890"},
                  "message_echoes": [{"from": "34960000000", "to": "%s", "id": "%s", "timestamp": "%d", "type": "audio",
                    "audio": {"mime_type": "audio/ogg; codecs=opus", "sha256": "c2hhMjU2", "id": "1000000000000987",
                              "voice": true}}]}}]}]}
                """.formatted(customer, newWamid(), Instant.now().getEpochSecond()));

        assertThat(events("pausa_negocio")).singleElement().asString().contains("\"tipo\":\"eco_pausa\"");
        assertThat(events("mensaje_recibido")).as("el eco no es un mensaje de cliente").isEmpty();

        deliver(messages("""
                {"from": "%s", "id": "%s", "timestamp": "%d", "type": "audio",
                 "audio": {"mime_type": "audio/ogg; codecs=opus", "sha256": "c2hhMjU2", "id": "1000000000000988", "voice": true}}
                """.formatted(customer, newWamid(), Instant.now().getEpochSecond())));

        assertThat(sentMessages).isEmpty();
        assertThat(events("atencion")).singleElement().asString()
                .contains("\"resultado\":\"silenciado\",\"motivo\":\"pausa_negocio\"");
    }

    /**
     * Una nota de voz de punta a punta: se descarga, se transcribe y la IA contesta a lo que dijo. Los eventos que
     * deja cumplen su esquema, van unidos por la referencia del mensaje y ninguno lleva el texto ni el id del medio.
     */
    @Test
    void unaNotaDeVozSeTranscribeYLaContestaLaIa() throws Exception {
        transcription.hearing("¿Cuánto cuesta una limpieza facial?");

        deliver(messages("""
                {"from": "%s", "id": "%s", "timestamp": "%d", "type": "audio",
                 "audio": {"mime_type": "audio/ogg; codecs=opus", "sha256": "c2hhMjU2", "id": "1000000000000999", "voice": true}}
                """.formatted(newPhone(), newWamid(), Instant.now().getEpochSecond())));

        assertThat(sentMessages).singleElement().asString().endsWith("respuesta de claude-vertex");
        assertThat(events("mensaje_recibido")).singleElement().asString().contains("\"contacto\":null", "\"tipo\":\"audio\"");
        assertThat(events("transcripcion")).singleElement().asString().contains("\"resultado\":\"ok\"", "\"nota_de_voz\":true",
                "\"duracion_s\":5,", "\"idioma\":\"es-es\"");
        assertThat(events("atencion")).singleElement().asString().contains("\"schema_version\":10",
                "\"resultado\":\"respondido\",\"motivo\":\"ia\"", "\"origen\":\"audio\"");
        String ref = events("atencion").getFirst().replaceAll(".*\"ref_mensaje\":\"([^\"]+)\".*", "$1");
        assertThat(events("transcripcion").getFirst()).contains(ref);
        assertThat(events("mensaje_recibido").getFirst()).contains(ref);
        assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage)
                .noneMatch(line -> line.contains("1000000000000999") || line.contains("limpieza"));
    }

    /** Las líneas de ese evento, ya validadas contra su esquema. */
    private List<String> events(String name) {
        List<String> lines = appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        lines.forEach(line -> assertThat(EventSchemas.errors(line)).as(line).isEmpty());
        return lines.stream().filter(line -> line.startsWith("{\"evento\":\"" + name + "\"")).toList();
    }

    private void deliver(String json) throws Exception {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        mvc.perform(post("/webhook/whatsapp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .header("X-Hub-Signature-256",
                                "sha256=" + HexFormat.of().formatHex(new WebhookSignatureVerifier(APP_SECRET).hmac(body))))
                .andExpect(status().isOk());
    }

    private static String messages(String messagesJson) {
        return """
                {"object": "whatsapp_business_account", "entry": [{"id": "100000000000999", "changes": [{
                  "field": "messages", "value": {"messaging_product": "whatsapp",
                  "metadata": {"display_phone_number": "34960000000", "phone_number_id": "1234567890"},
                  "messages": [%s]}}]}]}
                """.formatted(messagesJson);
    }

    /** Un contacto nuevo en cada test: el contexto y sus contadores se comparten. */
    private static String newPhone() {
        return "346" + String.format("%08d", new Random().nextInt(100_000_000));
    }

    private static String newWamid() {
        return "wamid.VOZ." + UUID.randomUUID();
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

        /** Meta y Google, de pruebas: una nota de 5 s construida al momento y la transcripción que se le programe. */
        @Bean
        MediaDownloader mediaDownloader() {
            return new FakeMediaDownloader();
        }

        @Bean
        FakeTranscription transcriptionPort() {
            return new FakeTranscription();
        }
    }
}
