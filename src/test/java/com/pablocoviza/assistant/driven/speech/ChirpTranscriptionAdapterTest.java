package com.pablocoviza.assistant.driven.speech;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.pablocoviza.assistant.application.port.out.TranscriptionPort.Failure;
import com.pablocoviza.assistant.application.port.out.TranscriptionPort.Result;
import com.pablocoviza.assistant.domain.model.AudioClip;
import com.pablocoviza.assistant.domain.model.Transcript;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * El adaptador de Chirp 3 con el cliente HTTP de verdad contra un servidor local que hace de Speech-to-Text V2
 * (docs/voz/03-diseno.md, 3.16). La forma de la petición y de la respuesta es la que confirmó la prueba de humo del
 * paso 2 (docs/voz/01-hechos.md, apartado 12).
 */
class ChirpTranscriptionAdapterTest {

    private static final String ROUTE = "/v2/projects/acme-prueba/locations/eu/recognizers/_:recognize";
    private static final String TOKEN = "ya29.MARCA-DEL-TOKEN";
    private static final byte[] AUDIO = "OggS-MARCA-DEL-AUDIO-de-prueba".getBytes(StandardCharsets.US_ASCII);
    private static final AudioClip CLIP = new AudioClip(AUDIO, "audio/ogg; codecs=opus", Duration.ofMillis(3_400));
    private static final String OK = """
            {"results": [
               {"alternatives": [{"transcript": "Vull una cita demà ", "confidence": 0.93}], "resultEndOffset": "2.1s",
                "languageCode": "ca-ES"},
               {"alternatives": [{"transcript": "a les cinc MARCA-DEL-TEXTO", "confidence": 0.9}], "languageCode": "ca-ES"},
               {"resultEndOffset": "3.4s"}],
             "metadata": {"totalBilledDuration": "3.500s", "requestId": "abc"}}
            """;

    private final Deque<HttpHandler> answers = new ArrayDeque<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private final List<String> authorizations = new CopyOnWriteArrayList<>();
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    private HttpServer server;
    private Duration timeout = Duration.ofSeconds(2);

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable);
            thread.setDaemon(true);
            return thread;
        }));
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI());
            authorizations.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            HttpHandler answer;
            synchronized (answers) {
                answer = answers.size() > 1 ? answers.poll() : answers.peek();
            }
            if (answer == null) {
                reply(exchange, 404, "{}");
            } else {
                answer.handle(exchange);
            }
        });
        server.start();
        appender.start();
        root.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        root.detachAppender(appender);
        server.stop(0);
    }

    @Test
    void mandaElAudioAChirp3YDevuelveElTextoElIdiomaYLosSegundosFacturados() throws Exception {
        answers.add(exchange -> reply(exchange, 200, OK));

        Result result = adapter().transcribe(CLIP, in(Duration.ofSeconds(5)));

        assertThat(result).isEqualTo(new Result.Transcribed(new Transcript("Vull una cita demà a les cinc MARCA-DEL-TEXTO", "ca-es", 4), 0));
        assertThat(requests).containsExactly("POST " + ROUTE);
        assertThat(authorizations).containsExactly("Bearer " + TOKEN);
        JsonNode body = JsonMapper.builder().build().readTree(bodies.getFirst());
        assertThat(body.at("/config/model").asString()).isEqualTo("chirp_3");
        assertThat(body.at("/config/languageCodes").valueStream().map(JsonNode::asString).toList())
                .as("castellano primero: el orden que mejor salió en el banco de pruebas").containsExactly("es-ES", "ca-ES");
        assertThat(body.at("/config/autoDecodingConfig").isObject()).isTrue();
        assertThat(body.at("/content").asString()).isEqualTo(Base64.getEncoder().encodeToString(AUDIO));
        assertThat(result.toString()).as("el texto no se imprime").doesNotContain("MARCA", "cita");
    }

    /** Silencio o ruido: Google contesta sin resultados y aun así factura. */
    @Test
    void unAudioEnElQueNoSeEntiendeNadaDevuelveTextoVacio() {
        answers.add(exchange -> reply(exchange, 200, "{\"metadata\": {\"totalBilledDuration\": \"2s\"}}"));

        assertThat(adapter().transcribe(CLIP, in(Duration.ofSeconds(5)))).isEqualTo(new Result.Transcribed(new Transcript("", null, 2), 0));
    }

    /**
     * Sin la duración facturada no vale la leída del fichero, que la escribe quien lo manda y puede mentir a la baja: se
     * cuenta lo más que cabe en una llamada, 60 s (revisión del 12/11/2026). Un idioma con forma rara no se guarda.
     */
    @Test
    void sinSegundosFacturadosCuentaElMaximoDeUnaLlamada() {
        answers.add(exchange -> reply(exchange, 200,
                "{\"results\": [{\"alternatives\": [{\"transcript\": \"hola\"}], \"languageCode\": \"<b>es</b>\"}]}"));
        answers.add(exchange -> reply(exchange, 200, "{\"results\": [{\"alternatives\": [{\"transcript\": \"hola\"}]}],"
                + " \"metadata\": {\"totalBilledDuration\": \"mucho\"}}"));

        assertThat(adapter().transcribe(CLIP, in(Duration.ofSeconds(5)))).isEqualTo(new Result.Transcribed(new Transcript("hola", null, 60), 0));
        assertThat(adapter().transcribe(CLIP, in(Duration.ofSeconds(5)))).isEqualTo(new Result.Transcribed(new Transcript("hola", null, 60), 0));
    }

    @Test
    void unErrorDelServidorSeReintentaUnaVez() {
        answers.add(exchange -> reply(exchange, 503, "{\"error\": {\"code\": 503}}"));
        answers.add(exchange -> reply(exchange, 200, OK));

        assertThat(adapter().transcribe(CLIP, in(Duration.ofSeconds(5)))).isInstanceOf(Result.Transcribed.class);
        assertThat(requests).hasSize(2);
    }

    /** Un error claro de Google no se cobra: no cuenta como llamada sin respuesta. */
    @Test
    void dosErroresDelServidorSonUnFalloQueNoSeCuenta() {
        answers.add(exchange -> reply(exchange, 500, "{\"error\": {\"message\": \"MARCA-DEL-CUERPO\"}}"));

        assertThat(adapter().transcribe(CLIP, in(Duration.ofSeconds(5)))).isEqualTo(new Result.Failed(Failure.ERROR, 0));
        assertThat(requests).as("un reintento y no más").hasSize(2);
    }

    /** Un 4xx (un permiso que falta, un audio que no admite) no mejora por repetirlo. */
    @Test
    void unErrorDelClienteNoSeReintentaNiSeCuenta() {
        answers.add(exchange -> reply(exchange, 403, "{\"error\": {\"status\": \"PERMISSION_DENIED\", \"message\": \"MARCA-DEL-CUERPO\"}}"));

        assertThat(adapter().transcribe(CLIP, in(Duration.ofSeconds(5)))).isEqualTo(new Result.Failed(Failure.ERROR, 0));
        assertThat(requests).hasSize(1);
    }

    /** La llamada salió y no hubo respuesta a tiempo: puede haberse cobrado, y se cuenta aunque el reintento salga bien. */
    @Test
    void unaLlamadaSinRespuestaSeCuentaAunqueElReintentoSalgaBien() {
        timeout = Duration.ofMillis(300);
        answers.add(exchange -> {
            sleep(1_200);
            reply(exchange, 200, OK);
        });
        answers.add(exchange -> reply(exchange, 200, OK));

        Result result = adapter().transcribe(CLIP, in(Duration.ofSeconds(5)));

        assertThat(result).isInstanceOfSatisfying(Result.Transcribed.class, transcribed -> {
            assertThat(transcribed.unansweredAttempts()).isEqualTo(1);
            assertThat(transcribed.transcript().billedSeconds()).isEqualTo(4);
        });
    }

    @Test
    void dosLlamadasSinRespuestaSeCuentanLasDos() {
        timeout = Duration.ofMillis(300);
        answers.add(exchange -> {
            sleep(1_200);
            reply(exchange, 200, OK);
        });
        long start = System.nanoTime();

        assertThat(adapter().transcribe(CLIP, in(Duration.ofSeconds(5)))).isEqualTo(new Result.Failed(Failure.SIN_RESPUESTA, 2));
        assertThat(requests).hasSize(2);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(1_100));
    }

    /** Sin respuesta y luego un error claro: el fallo es el error, pero la primera llamada se cuenta. */
    @Test
    void unaLlamadaSinRespuestaSeCuentaAunqueElReintentoFalle() {
        timeout = Duration.ofMillis(300);
        answers.add(exchange -> {
            sleep(1_200);
            reply(exchange, 200, OK);
        });
        answers.add(exchange -> reply(exchange, 500, "{}"));

        assertThat(adapter().transcribe(CLIP, in(Duration.ofSeconds(5)))).isEqualTo(new Result.Failed(Failure.ERROR, 1));
    }

    /** El plazo de la etapa manda: sin plazo no se llama, y si se acaba durante la llamada no hay reintento. */
    /** Si paran el hilo a mitad (la instancia se apaga), no se lanza otra llamada con el audio. */
    @Test
    void siInterrumpenElHiloNoHaySegundoIntento() throws Exception {
        answers.add(exchange -> {
            sleep(1_200);
            reply(exchange, 200, OK);
        });
        answers.add(exchange -> reply(exchange, 200, OK));
        ChirpTranscriptionAdapter adapter = adapter();
        java.util.concurrent.atomic.AtomicReference<Result> result = new java.util.concurrent.atomic.AtomicReference<>();
        Thread caller = new Thread(() -> result.set(adapter.transcribe(CLIP, in(Duration.ofSeconds(10)))));
        caller.start();
        while (requests.isEmpty()) {
            sleep(10);
        }

        caller.interrupt();
        caller.join(5_000);
        sleep(300);

        assertThat(result.get()).isEqualTo(new Result.Failed(Failure.SIN_RESPUESTA, 1));
        assertThat(requests).hasSize(1);
    }

    @Test
    void noPasaDelPlazoDeLaEtapa() {
        answers.add(exchange -> {
            sleep(1_200);
            reply(exchange, 200, OK);
        });

        assertThat(adapter().transcribe(CLIP, Instant.now().minusMillis(1))).isEqualTo(new Result.Failed(Failure.SIN_PLAZO, 0));
        assertThat(requests).isEmpty();

        long start = System.nanoTime();
        assertThat(adapter().transcribe(CLIP, in(Duration.ofMillis(300)))).isEqualTo(new Result.Failed(Failure.SIN_RESPUESTA, 1));
        assertThat(requests).as("sin plazo no hay reintento").hasSize(1);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(1_000));
    }

    /** Si no se llega a conectar, la llamada no salió: es un fallo, pero no hay nada que contar. */
    @Test
    void siNoSePuedeConectarNoHayNadaQueContar() {
        int port = server.getAddress().getPort();
        server.stop(0);
        ChirpTranscriptionAdapter adapter = new ChirpTranscriptionAdapter(
                new ChirpSettings("http://127.0.0.1:" + port, "acme-prueba", List.of("es-ES", "ca-ES"), timeout), () -> TOKEN,
                Clock.systemUTC());

        assertThat(adapter.transcribe(CLIP, in(Duration.ofSeconds(5)))).isEqualTo(new Result.Failed(Failure.ERROR, 0));
    }

    @Test
    void noSigueUnaRedireccion() {
        answers.add(exchange -> {
            exchange.getResponseHeaders().add("Location", "http://127.0.0.1:" + server.getAddress().getPort() + "/otro-sitio");
            reply(exchange, 307, "");
        });

        assertThat(adapter().transcribe(CLIP, in(Duration.ofSeconds(5)))).isEqualTo(new Result.Failed(Failure.ERROR, 0));
        assertThat(requests).containsExactly("POST " + ROUTE);
    }

    /** Chirp 3 no admite más de 1 minuto en una llamada: no se manda. Tampoco si no hay token. */
    @Test
    void loQueNoSePuedeMandarNoSeManda() {
        answers.add(exchange -> reply(exchange, 200, OK));
        AudioClip long61 = new AudioClip(AUDIO, "audio/ogg; codecs=opus", Duration.ofSeconds(61));
        ChirpTranscriptionAdapter withoutToken = new ChirpTranscriptionAdapter(settings(), () -> {
            throw new IllegalStateException("sin credenciales MARCA-DEL-TOKEN");
        }, Clock.systemUTC());

        assertThat(adapter().transcribe(long61, in(Duration.ofSeconds(5)))).isEqualTo(new Result.Failed(Failure.ERROR, 0));
        assertThat(withoutToken.transcribe(CLIP, in(Duration.ofSeconds(5)))).isEqualTo(new Result.Failed(Failure.ERROR, 0));
        assertThat(requests).isEmpty();
    }

    @Test
    void unaRespuestaQueNoEsJsonEsUnFallo() {
        answers.add(exchange -> reply(exchange, 200, "<html>MARCA-DEL-CUERPO</html>"));

        assertThat(adapter().transcribe(CLIP, in(Duration.ofSeconds(5)))).as("Google contestó 200: puede haberlo cobrado")
                .isEqualTo(new Result.Failed(Failure.ERROR, 1));
    }

    /** Por ningún camino salen al log el token, el audio (tampoco en base64), el texto ni el cuerpo de un error. */
    @Test
    void ningunCaminoEscribeElTokenElAudioNiElTextoEnElLog() throws Exception {
        mandaElAudioAChirp3YDevuelveElTextoElIdiomaYLosSegundosFacturados();
        reset();
        dosErroresDelServidorSonUnFalloQueNoSeCuenta();
        reset();
        unErrorDelClienteNoSeReintentaNiSeCuenta();
        reset();
        unaRespuestaQueNoEsJsonEsUnFallo();
        reset();
        loQueNoSePuedeMandarNoSeManda();
        reset();
        dosLlamadasSinRespuestaSeCuentanLasDos();

        String logs = String.join("\n", appender.list.stream()
                .map(event -> event.getFormattedMessage() + " " + (event.getThrowableProxy() == null ? ""
                        : event.getThrowableProxy().getMessage()))
                .toList());
        assertThat(logs).as("los fallos se registran").contains("transcripción");
        assertThat(logs).doesNotContain("MARCA", "Vull", "cita", "T2dnUy", Base64.getEncoder().encodeToString(AUDIO), TOKEN);
    }

    private void reset() {
        answers.clear();
        requests.clear();
        bodies.clear();
        authorizations.clear();
    }

    private ChirpTranscriptionAdapter adapter() {
        return new ChirpTranscriptionAdapter(settings(), () -> TOKEN, Clock.systemUTC());
    }

    private ChirpSettings settings() {
        return new ChirpSettings("http://127.0.0.1:" + server.getAddress().getPort(), "acme-prueba", List.of("es-ES", "ca-ES"), timeout);
    }

    private static Instant in(Duration duration) {
        return Instant.now().plus(duration);
    }

    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        try {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                exchange.getResponseBody().write(bytes);
            }
        } catch (IOException e) {
            // El cliente ya se fue.
        } finally {
            exchange.close();
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
