package com.pablocoviza.assistant.driving.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.StackTraceElementProxy;
import ch.qos.logback.core.read.ListAppender;
import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.port.out.MediaDownloader;
import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.application.settings.MediaDownloadSettings;
import com.pablocoviza.assistant.driven.gcp.GoogleAccessTokens;
import com.pablocoviza.assistant.driven.whatsapp.WhatsAppMediaDownloader;
import com.pablocoviza.assistant.infrastructure.config.AssistantProperties;
import com.pablocoviza.assistant.support.EventSchemas;
import com.pablocoviza.assistant.support.FakeAiProvider;
import com.pablocoviza.assistant.support.OggOpusBuilder;
import com.pablocoviza.assistant.support.SameThreadExecutorService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * El audio no deja rastro (docs/voz/03-diseno.md, 3.5 y la pieza 10 del plan de tests). La aplicación entera, con la
 * descarga y la transcripción de verdad contra dos servidores locales que hacen de Meta y de Google, recibe notas de
 * voz con marcas reconocibles en los bytes, la URL de descarga, el id del medio, los dos tokens y el texto que devuelve
 * la transcripción. Ninguna puede aparecer en un log ni en un evento, tal cual o en base64, tampoco cuando la descarga
 * o la transcripción fallan, que es donde una excepción arrastra la URL o el cuerpo de la respuesta. Y no queda ningún
 * fichero temporal con el audio.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "assistant.voice.enabled=true",
        "assistant.voice.businesses=estudio-nora",
        "assistant.voice.transcription.project=acme-prueba",
        "assistant.voice.transcription.timeout=400ms"})
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class VoicePrivacyLogTest {

    private static final String APP_SECRET = "secreto-de-prueba";
    private static final String PHONE_NUMBER_ID = "1234567890";
    private static final String BYTES_MARK = "MARCA-EN-LOS-BYTES-DEL-AUDIO-7f3a";
    private static final String URL_MARK = "MARCAENLAURL9c41";
    private static final String HASH_MARK = "MARCAENELHASH5b77";
    private static final String META_TOKEN = "TOKENDEMETAMARCA0d2e";
    private static final String GOOGLE_TOKEN = "TOKENDEGOOGLEMARCA6a18";
    private static final String TEXT_MARK = "zarzaparrilla";
    private static final byte[] NOTE = markedNote();

    /** Qué hacen los dos servidores con la siguiente nota. */
    private enum Mode {
        OK, MEDIA_INFO_FAILS, DOWNLOAD_FAILS, FOREIGN_URL, TOO_LARGE, CHIRP_REJECTS, CHIRP_SILENT,
        /** Meta da una URL que no es una URL: el JDK lanza una excepción con la URL entera en su mensaje. */
        BROKEN_URL,
        /** El token de Google trae un salto de línea: el JDK lanza una excepción con el token en su mensaje. */
        BROKEN_GOOGLE_TOKEN,
        /** No se puede sacar el token de Google, y la excepción lo lleva en su mensaje. */
        GOOGLE_TOKEN_FAILS
    }

    private static volatile Mode mode = Mode.OK;
    private static volatile String heard = "";
    private static final List<String> metaAuthorizations = new CopyOnWriteArrayList<>();
    private static final List<String> chirpBodies = new CopyOnWriteArrayList<>();
    private static final HttpServer META = start(VoicePrivacyLogTest::meta);
    private static final HttpServer CHIRP = start(VoicePrivacyLogTest::chirp);

    @DynamicPropertySource
    static void servers(DynamicPropertyRegistry registry) {
        registry.add("assistant.whatsapp.api-base-url", () -> base(META) + "/v25.0");
        registry.add("assistant.whatsapp.access-tokens." + PHONE_NUMBER_ID, () -> META_TOKEN);
        registry.add("assistant.voice.transcription.base-url", () -> base(CHIRP));
    }

    @AfterAll
    static void stopServers() {
        META.stop(0);
        CHIRP.stop(0);
    }

    @Autowired
    private WhatsAppWebhookController controller;

    @Autowired
    private List<String> sentMessages;

    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    private final List<String> mediaIds = new ArrayList<>();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        appender.start();
        root.addAppender(appender);
        sentMessages.clear();
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @AfterEach
    void tearDown() {
        root.detachAppender(appender);
    }

    @Test
    void niElAudioNiSuUrlNiLosTokensNiElTextoDejanRastroEnLosLogsNiEnLosEventos(CapturedOutput output) throws Exception {
        long started = System.currentTimeMillis() - 2_000;

        note(Mode.OK, "¿Tenéis " + TEXT_MARK + " para el pelo? Es para un regalo");
        note(Mode.OK, "Oye, quiero hablar con una persona, que lo de la " + TEXT_MARK + " no lo entiendo");
        note(Mode.OK, "Estoy embarazada, ¿la " + TEXT_MARK + " me puede sentar mal?");
        note(Mode.MEDIA_INFO_FAILS, "");
        note(Mode.DOWNLOAD_FAILS, "");
        note(Mode.FOREIGN_URL, "");
        note(Mode.TOO_LARGE, "");
        note(Mode.CHIRP_REJECTS, "");
        note(Mode.CHIRP_SILENT, "");
        note(Mode.BROKEN_URL, "");
        note(Mode.BROKEN_GOOGLE_TOKEN, "");
        note(Mode.GOOGLE_TOKEN_FAILS, "");

        String logs = String.join("\n", appender.list.stream().map(VoicePrivacyLogTest::render).toList());
        List<String> events = appender.list.stream().filter(event -> event.getLoggerName().equals("asistente.eventos"))
                .map(ILoggingEvent::getFormattedMessage).toList();

        // Los caminos se han recorrido de verdad, con la descarga y la transcripción reales.
        assertThat(metaAuthorizations).as("la descarga usa el token del número").contains("Bearer " + META_TOKEN);
        assertThat(chirpBodies).as("el audio llega a la transcripción, en base64").isNotEmpty()
                .allMatch(body -> body.contains(Base64.getEncoder().encodeToString(NOTE).substring(0, 60)));
        assertThat(sentMessages).hasSize(12);
        assertThat(sentMessages.getFirst()).endsWith("respuesta de claude-vertex");
        events.forEach(line -> assertThat(EventSchemas.errors(line)).as(line).isEmpty());
        assertThat(results(events)).containsExactly("ok", "ok", "ok", "descarga_fallida", "descarga_fallida",
                "descarga_fallida", "demasiado_grande", "transcripcion_fallida", "transcripcion_sin_respuesta",
                "descarga_fallida", "transcripcion_fallida", "transcripcion_fallida");
        assertThat(events.stream().filter(line -> line.startsWith("{\"evento\":\"atencion\"")).count())
                .isEqualTo(events.stream().filter(line -> line.startsWith("{\"evento\":\"mensaje_recibido\"")).count())
                .isEqualTo(12);
        assertThat(events).anyMatch(line -> line.startsWith("{\"evento\":\"atencion\"") && line.contains("\"motivo\":\"persona\""))
                .anyMatch(line -> line.startsWith("{\"evento\":\"atencion\"") && line.contains("\"motivo\":\"salud\"")
                        && line.contains("\"contacto\":null"));

        // Ninguna marca, tal cual o en base64, en nada de lo que acabaría en Cloud Logging.
        assertThat(logs).doesNotContain(BYTES_MARK, URL_MARK, HASH_MARK, META_TOKEN, GOOGLE_TOKEN, TEXT_MARK, "embarazada",
                "regalo", "Bearer", "/descarga/", "OggS", "OpusHead");
        for (String secret : List.of(BYTES_MARK, URL_MARK, HASH_MARK, META_TOKEN, GOOGLE_TOKEN, TEXT_MARK)) {
            base64Forms(secret).forEach(encoded -> assertThat(logs).as("en base64: " + secret).doesNotContain(encoded));
        }
        String audioInBase64 = Base64.getEncoder().encodeToString(NOTE);
        assertThat(logs).as("el audio en base64").doesNotContain(audioInBase64.substring(0, 24))
                .doesNotContain(audioInBase64.substring(audioInBase64.length() - 24));
        mediaIds.forEach(id -> assertThat(logs).as("el id del medio").doesNotContain(id));
        assertThat(logs).as("ni 9 cifras seguidas: ni teléfonos ni ids de medio").doesNotContainPattern("\\d{9,}");

        // Tampoco en lo que se escribe directamente en la salida (un printStackTrace, un error sin capturar en otro hilo):
        // en Cloud Run también acaba en Cloud Logging.
        String printed = output.getAll();
        assertThat(printed).as("la salida estándar y la de errores").doesNotContain(BYTES_MARK, URL_MARK, HASH_MARK, META_TOKEN,
                GOOGLE_TOKEN, TEXT_MARK, "embarazada", "regalo", "Bearer", "/descarga/", "OpusHead", audioInBase64.substring(0, 24));
        mediaIds.forEach(id -> assertThat(printed).as("el id del medio, en la salida").doesNotContain(id));

        // Y no queda en disco: ningún fichero temporal reciente lleva los bytes del audio.
        assertThat(recentTempFilesWith(BYTES_MARK.getBytes(StandardCharsets.US_ASCII), started)).isEmpty();
    }

    /** Manda una nota de voz por el webhook firmado, con un contacto, un wamid y un id de medio nuevos. */
    private void note(Mode next, String transcript) throws Exception {
        mode = next;
        heard = transcript;
        String mediaId = "19" + String.format("%016d", Math.abs(new Random().nextLong()) % 10_000_000_000_000_000L);
        mediaIds.add(mediaId);
        String phone = "346" + String.format("%08d", new Random().nextInt(100_000_000));
        byte[] body = """
                {"object": "whatsapp_business_account", "entry": [{"id": "100000000000999", "changes": [{
                  "field": "messages", "value": {"messaging_product": "whatsapp",
                  "metadata": {"display_phone_number": "34960000000", "phone_number_id": "%s"},
                  "messages": [{"from": "%s", "id": "wamid.VOZ.%s", "timestamp": "%d", "type": "audio",
                    "audio": {"mime_type": "audio/ogg; codecs=opus", "sha256": "c2hhMjU2", "id": "%s", "voice": true}}]}}]}]}
                """.formatted(PHONE_NUMBER_ID, phone, UUID.randomUUID(), Instant.now().getEpochSecond(), mediaId)
                .getBytes(StandardCharsets.UTF_8);
        mvc.perform(post("/webhook/whatsapp").contentType(MediaType.APPLICATION_JSON).content(body)
                        .header("X-Hub-Signature-256",
                                "sha256=" + HexFormat.of().formatHex(new WebhookSignatureVerifier(APP_SECRET).hmac(body))))
                .andExpect(status().isOk());
    }

    /** Hace de Meta: la consulta del medio (con su URL) y la descarga. Los fallos devuelven lo que no debe salir. */
    private static void meta(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        metaAuthorizations.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
        if (path.startsWith("/descarga/")) {
            if (mode == Mode.DOWNLOAD_FAILS) {
                respond(exchange, 500, ("No se pudo servir " + exchange.getRequestURI() + " con el token " + META_TOKEN)
                        .getBytes(StandardCharsets.UTF_8));
            } else {
                respond(exchange, 200, NOTE);
            }
            return;
        }
        String mediaId = path.substring(path.lastIndexOf('/') + 1);
        if (mode == Mode.MEDIA_INFO_FAILS) {
            respond(exchange, 400, ("{\"error\":{\"message\":\"Unsupported get request. Object with ID '" + mediaId
                    + "' does not exist, token " + META_TOKEN + "\",\"type\":\"GraphMethodException\",\"code\":100}}")
                    .getBytes(StandardCharsets.UTF_8));
            return;
        }
        String host = mode == Mode.FOREIGN_URL ? "http://descargas.malo.example" : base(META);
        String broken = mode == Mode.BROKEN_URL ? " con espacios" : "";
        long size = mode == Mode.TOO_LARGE ? 50_000_000L : NOTE.length;
        respond(exchange, 200, ("{\"messaging_product\":\"whatsapp\",\"url\":\"" + host + "/descarga/" + URL_MARK + broken + "?hash="
                + HASH_MARK + "\",\"mime_type\":\"audio/ogg\",\"sha256\":\"c2hhMjU2\",\"file_size\":" + size + ",\"id\":\""
                + mediaId + "\"}").getBytes(StandardCharsets.UTF_8));
    }

    /** Hace de Chirp 3: devuelve el texto, un 400 que repite lo que recibió, o no contesta a tiempo. */
    private static void chirp(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        chirpBodies.add(body);
        if (mode == Mode.CHIRP_REJECTS) {
            respond(exchange, 400, ("{\"error\":{\"code\":400,\"message\":\"Invalid audio content: "
                    + body.substring(0, Math.min(400, body.length())).replace("\"", "'") + " (" + TEXT_MARK + ", "
                    + exchange.getRequestHeaders().getFirst("Authorization") + ")\",\"status\":\"INVALID_ARGUMENT\"}}")
                    .getBytes(StandardCharsets.UTF_8));
            return;
        }
        if (mode == Mode.CHIRP_SILENT) {
            try {
                Thread.sleep(1_200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        respond(exchange, 200, ("{\"results\":[{\"alternatives\":[{\"transcript\":\"" + heard + "\",\"confidence\":0.93}],"
                + "\"resultEndOffset\":\"3s\",\"languageCode\":\"es-es\"}],\"metadata\":{\"totalBilledDuration\":\"3s\"}}")
                .getBytes(StandardCharsets.UTF_8));
    }

    private static void respond(HttpExchange exchange, int status, byte[] body) throws IOException {
        try (exchange) {
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
        } catch (IOException e) {
            // Quien llamaba ya se fue (tiempo agotado): es lo que prueba ese caso.
        }
    }

    private interface Handler {
        void handle(HttpExchange exchange) throws IOException;
    }

    private static HttpServer start(Handler handler) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", handler::handle);
            server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String base(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** Una nota de voz de 3 s con la marca dentro del audio: en el primer paquete de cada página. */
    private static byte[] markedNote() {
        OggOpusBuilder ogg = new OggOpusBuilder().headers();
        byte[] mark = BYTES_MARK.getBytes(StandardCharsets.US_ASCII);
        for (int page = 1; page <= 3; page++) {
            List<byte[]> packets = OggOpusBuilder.packets(50, OggOpusBuilder.TOC_20_MS);
            System.arraycopy(mark, 0, packets.getFirst(), 1, mark.length);
            ogg.page(page == 3 ? 0x04 : 0, page == 3 ? 3_000L * 48 + OggOpusBuilder.PRE_SKIP : page * 50L * 960, packets);
        }
        return ogg.bytes();
    }

    /** Lo mismo en base64, en las tres posiciones en las que puede caer dentro de un texto más largo. */
    private static List<String> base64Forms(String secret) {
        List<String> forms = new ArrayList<>();
        for (String prefix : List.of("", "x", "xx")) {
            String encoded = Base64.getEncoder().withoutPadding()
                    .encodeToString((prefix + secret).getBytes(StandardCharsets.UTF_8));
            // Sin los extremos, que dependen de lo que haya al lado.
            forms.add(encoded.substring(4, encoded.length() - 4));
        }
        return forms;
    }

    private static List<String> results(List<String> events) {
        return events.stream().filter(line -> line.startsWith("{\"evento\":\"transcripcion\""))
                .map(line -> line.replaceAll(".*\"resultado\":\"([a-z_]+)\".*", "$1")).toList();
    }

    /**
     * Los ficheros del directorio temporal tocados desde since que contienen esos bytes. Lo que no se deja leer (carpetas
     * y ficheros de otros procesos) se salta sin dejar de mirar el resto.
     */
    private static List<Path> recentTempFilesWith(byte[] mark, long since) throws IOException {
        List<Path> found = new ArrayList<>();
        Files.walkFileTree(Path.of(System.getProperty("java.io.tmpdir")), java.util.Set.of(), 3,
                new java.nio.file.SimpleFileVisitor<>() {
                    @Override
                    public java.nio.file.FileVisitResult visitFile(Path file, java.nio.file.attribute.BasicFileAttributes attrs) {
                        try {
                            if (attrs.isRegularFile() && attrs.lastModifiedTime().toMillis() >= since && attrs.size() <= 5_000_000
                                    && contains(Files.readAllBytes(file), mark)) {
                                found.add(file);
                            }
                        } catch (IOException | SecurityException e) {
                            // De otro proceso: no es de esta aplicación.
                        }
                        return java.nio.file.FileVisitResult.CONTINUE;
                    }

                    @Override
                    public java.nio.file.FileVisitResult visitFileFailed(Path file, IOException e) {
                        return java.nio.file.FileVisitResult.CONTINUE;
                    }
                });
        return found;
    }

    private static boolean contains(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    /**
     * Todo lo que acabaría en Cloud Logging: el mensaje, lo que lleve el contexto del log (MDC y pares clave-valor) y las
     * excepciones con sus mensajes y su pila, también las causas y las suprimidas.
     */
    private static String render(ILoggingEvent event) {
        StringBuilder out = new StringBuilder(event.getFormattedMessage());
        out.append('\n').append(event.getMDCPropertyMap());
        if (event.getKeyValuePairs() != null) {
            out.append('\n').append(event.getKeyValuePairs());
        }
        render(event.getThrowableProxy(), out);
        return out.toString();
    }

    private static void render(IThrowableProxy thrown, StringBuilder out) {
        for (IThrowableProxy t = thrown; t != null; t = t.getCause()) {
            out.append('\n').append(t.getClassName()).append(": ").append(t.getMessage());
            for (StackTraceElementProxy frame : t.getStackTraceElementProxyArray()) {
                out.append('\n').append(frame.getSTEAsString());
            }
            if (t.getSuppressed() != null) {
                for (IThrowableProxy suppressed : t.getSuppressed()) {
                    render(suppressed, out);
                }
            }
        }
    }

    @TestConfiguration
    static class TestBeans {

        @Bean
        List<String> sentMessages() {
            return new CopyOnWriteArrayList<>();
        }

        @Bean
        List<AiProvider> aiProviders() {
            return List.of(new FakeAiProvider("claude-vertex"));
        }

        @Bean
        WhatsAppSender whatsAppSender(List<String> sentMessages) {
            return (business, to, text) -> {
                sentMessages.add(text);
                return Optional.empty();
            };
        }

        @Bean(destroyMethod = "close")
        ExecutorService attendExecutor() {
            return new SameThreadExecutorService();
        }

        /**
         * La descarga de verdad. Solo cambia qué direcciones admite: el servidor local que hace de Meta, que no puede
         * ser https. Cualquier otra se rechaza, como en producción las que no son de Meta.
         */
        @Bean
        MediaDownloader mediaDownloader(AssistantProperties properties, Clock clock) {
            return new WhatsAppMediaDownloader(properties.whatsapp().apiBaseUrl(), properties.whatsapp().accessTokens(),
                    MediaDownloadSettings.DEFAULT, uri -> "127.0.0.1".equals(uri.getHost()), clock);
        }

        /** El token de la cuenta de servicio, con su marca: la transcripción es la de verdad. */
        @Bean
        GoogleAccessTokens googleAccessTokens() {
            return () -> {
                if (mode == Mode.GOOGLE_TOKEN_FAILS) {
                    throw new IllegalStateException("No se pudo renovar el token " + GOOGLE_TOKEN,
                            new java.io.IOException("401 con " + GOOGLE_TOKEN));
                }
                return mode == Mode.BROKEN_GOOGLE_TOKEN ? GOOGLE_TOKEN + "\nsegunda-linea" : GOOGLE_TOKEN;
            };
        }
    }
}
