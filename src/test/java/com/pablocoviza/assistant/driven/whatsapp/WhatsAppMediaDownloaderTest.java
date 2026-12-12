package com.pablocoviza.assistant.driven.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.pablocoviza.assistant.application.port.out.MediaDownloader.Failure;
import com.pablocoviza.assistant.application.port.out.MediaDownloader.Result;
import com.pablocoviza.assistant.application.settings.MediaDownloadSettings;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.MediaRef;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * La descarga de un audio, con el cliente HTTP de verdad contra un servidor local que hace de Meta
 * (docs/voz/03-diseno.md, 3.3): la dirección se pide con el id del medio y luego se baja, las dos veces con el
 * token del número.
 */
class WhatsAppMediaDownloaderTest {

    private static final String MEDIA_ID = "1000000000000987";
    private static final String TOKEN = "token-MARCA-DEL-TOKEN";
    private static final String URL_PATH = "/media/MARCA-DE-LA-URL";
    private static final String META_ROUTE = "/v25.0/" + MEDIA_ID;
    private static final int MAX_BYTES = 64 * 1024;
    private static final Business NORA = new Business(new BusinessId("estudio-nora"), "Estudio Nora", "1234567890", "i",
            "f", "negocio@negocio.example", null, null, null, null, null, "100000000000999");
    private static final MediaRef MEDIA = new MediaRef(MEDIA_ID, "audio/ogg; codecs=opus", true);
    private static final byte[] AUDIO = "OggS-un-audio-de-prueba-MARCA-DEL-AUDIO".getBytes(StandardCharsets.US_ASCII);

    private final Map<String, HttpHandler> routes = new ConcurrentHashMap<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final List<String> authorizations = new CopyOnWriteArrayList<>();
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    private HttpServer server;
    private MediaDownloadSettings settings = new MediaDownloadSettings(MAX_BYTES, Duration.ofSeconds(2),
            Duration.ofSeconds(2), List.of("lookaside.fbsbx.com"));
    private Predicate<URI> allowed;

    @BeforeEach
    void setUp() throws IOException {
        server = start(routes, requests, authorizations);
        allowed = uri -> uri.getPort() == server.getAddress().getPort();
        appender.start();
        root.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        root.detachAppender(appender);
        server.stop(0);
    }

    @Test
    void pideLaDireccionConElIdYElNumeroYBajaElAudioConElToken() {
        metaGivesUrl();
        routes.put(URL_PATH, exchange -> bytes(exchange, 200, AUDIO));

        Result result = downloader().download(NORA, MEDIA, in(Duration.ofSeconds(5)));

        assertThat(result).isInstanceOfSatisfying(Result.Downloaded.class, audio -> assertThat(audio.bytes()).isEqualTo(AUDIO));
        assertThat(requests).containsExactly("GET " + META_ROUTE + "?phone_number_id=1234567890", "GET " + URL_PATH + "?mid=1");
        assertThat(authorizations).containsExactly("Bearer " + TOKEN, "Bearer " + TOKEN);
        assertThat(result.toString()).doesNotContain("MARCA");
    }

    /** La dirección caduca a los 5 minutos y puede dar 404: se pide otra, una vez. */
    @Test
    void siLaDireccionDa404PideOtraYBaja() {
        metaGivesUrl();
        AtomicInteger downloads = new AtomicInteger();
        routes.put(URL_PATH, exchange -> {
            if (downloads.incrementAndGet() == 1) {
                bytes(exchange, 404, "{\"error\": {\"code\": 100}}".getBytes(StandardCharsets.UTF_8));
            } else {
                bytes(exchange, 200, AUDIO);
            }
        });

        Result result = downloader().download(NORA, MEDIA, in(Duration.ofSeconds(5)));

        assertThat(result).isInstanceOf(Result.Downloaded.class);
        assertThat(count(META_ROUTE)).isEqualTo(2);
        assertThat(count(URL_PATH)).isEqualTo(2);
    }

    @Test
    void trasDosFallosNoHayTercerIntento() {
        metaGivesUrl();
        routes.put(URL_PATH, exchange -> bytes(exchange, 404, new byte[0]));

        Result result = downloader().download(NORA, MEDIA, in(Duration.ofSeconds(5)));

        assertThat(result).isEqualTo(new Result.Failed(Failure.DESCARGA));
        assertThat(count(META_ROUTE)).isEqualTo(2);
        assertThat(count(URL_PATH)).isEqualTo(2);
    }

    /** Un 5xx o cualquier otro estado de la descarga no es un 404: no se reintenta. */
    @Test
    void unErrorQueNoEs404NoSeReintenta() {
        metaGivesUrl();
        routes.put(URL_PATH, exchange -> bytes(exchange, 500, new byte[0]));

        assertThat(downloader().download(NORA, MEDIA, in(Duration.ofSeconds(5)))).isEqualTo(new Result.Failed(Failure.DESCARGA));
        assertThat(count(URL_PATH)).isEqualTo(1);
    }

    /** file_size llega como texto (así lo tipa Meta) o como número; si pasa del tope, ni se intenta bajar. */
    @Test
    void siMetaDiceQuePesaMasDelTopeNoLoBaja() {
        routes.put(URL_PATH, exchange -> bytes(exchange, 200, AUDIO));

        for (String size : List.of("\"" + (MAX_BYTES + 1) + "\"", String.valueOf(MAX_BYTES + 1), "\"16777216\"")) {
            routes.put(META_ROUTE, exchange -> json(exchange, 200, "{\"url\": \"" + base() + URL_PATH + "\", \"file_size\": " + size + "}"));

            assertThat(downloader().download(NORA, MEDIA, in(Duration.ofSeconds(5)))).as(size).isEqualTo(new Result.TooLarge());
        }
        assertThat(count(URL_PATH)).isZero();
    }

    /** file_size no es de fiar: si no viene, o miente, la descarga se corta al pasar del tope. */
    @Test
    void sinFileSizeLaDescargaSeCortaAlPasarDelTope() {
        routes.put(META_ROUTE, exchange -> json(exchange, 200, "{\"url\": \"" + base() + URL_PATH + "\", \"file_size\": \"12\"}"));
        routes.put(URL_PATH, exchange -> bytes(exchange, 200, new byte[MAX_BYTES + 1]));
        assertThat(downloader().download(NORA, MEDIA, in(Duration.ofSeconds(5)))).isEqualTo(new Result.TooLarge());

        // Sin Content-Length (a trozos), que es como no saber cuánto viene.
        routes.put(URL_PATH, exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream body = exchange.getResponseBody()) {
                for (int i = 0; i < 40; i++) {
                    body.write(new byte[8 * 1024]);
                }
            } catch (IOException e) {
                // El cliente corta al pasar del tope: es lo que se prueba.
            }
        });
        assertThat(downloader().download(NORA, MEDIA, in(Duration.ofSeconds(5)))).isEqualTo(new Result.TooLarge());

        routes.put(URL_PATH, exchange -> bytes(exchange, 200, new byte[MAX_BYTES]));
        assertThat(downloader().download(NORA, MEDIA, in(Duration.ofSeconds(5)))).as("justo el tope sí entra")
                .isInstanceOfSatisfying(Result.Downloaded.class, audio -> assertThat(audio.bytes()).hasSize(MAX_BYTES));
    }

    /** Una redirección podría llevar el token a otro sitio: no se sigue. */
    @Test
    void noSigueUnaRedireccion() {
        metaGivesUrl();
        routes.put(URL_PATH, exchange -> {
            exchange.getResponseHeaders().add("Location", base() + "/media/otro-sitio");
            bytes(exchange, 302, new byte[0]);
        });
        routes.put("/media/otro-sitio", exchange -> bytes(exchange, 200, AUDIO));

        assertThat(downloader().download(NORA, MEDIA, in(Duration.ofSeconds(5)))).isEqualTo(new Result.Failed(Failure.DESCARGA));
        assertThat(count("/media/otro-sitio")).isZero();
        assertThat(count(URL_PATH)).isEqualTo(1);
    }

    /** Si la dirección que da Meta no es de un dominio de Meta, el token no sale. */
    @Test
    void aUnDominioQueNoEsDeMetaNoLeMandaElToken() throws IOException {
        List<String> foreignRequests = new CopyOnWriteArrayList<>();
        HttpServer foreign = start(Map.of("/robo", exchange -> bytes(exchange, 200, AUDIO)), foreignRequests, new CopyOnWriteArrayList<>());
        try {
            routes.put(META_ROUTE, exchange -> json(exchange, 200,
                    "{\"url\": \"http://127.0.0.1:" + foreign.getAddress().getPort() + "/robo\"}"));

            assertThat(downloader().download(NORA, MEDIA, in(Duration.ofSeconds(5)))).isEqualTo(new Result.Failed(Failure.URL_NO_ADMITIDA));
            assertThat(foreignRequests).isEmpty();
            assertThat(count(META_ROUTE)).as("no es un fallo de red: no se reintenta").isEqualTo(1);
        } finally {
            foreign.stop(0);
        }
    }

    @Test
    void siMetaNoDaLaDireccionNoSeReintenta() {
        Map<String, HttpHandler> answers = Map.of(
                "401", exchange -> json(exchange, 401, "{\"error\": {\"code\": 190, \"message\": \"token " + TOKEN + "\"}}"),
                "500", exchange -> json(exchange, 500, "{}"),
                "sin url", exchange -> json(exchange, 200, "{\"mime_type\": \"audio/ogg\", \"id\": \"" + MEDIA_ID + "\"}"),
                "url vacía", exchange -> json(exchange, 200, "{\"url\": \"\"}"),
                "url que no es una dirección", exchange -> json(exchange, 200, "{\"url\": \"no es una url ni de lejos\"}"),
                "no es json", exchange -> json(exchange, 200, "<html>mantenimiento</html>"));
        answers.forEach((name, handler) -> {
            requests.clear();
            routes.put(META_ROUTE, handler);

            assertThat(downloader().download(NORA, MEDIA, in(Duration.ofSeconds(5)))).as(name).isEqualTo(new Result.Failed(Failure.SIN_URL));
            assertThat(requests).as(name).hasSize(1);
        });
    }

    @Test
    void sinTokenParaEseNumeroNoLlamaANadie() {
        metaGivesUrl();
        WhatsAppMediaDownloader downloader = new WhatsAppMediaDownloader(base() + "/v25.0", Map.of("999", TOKEN), settings,
                allowed, Clock.systemUTC());

        assertThat(downloader.download(NORA, MEDIA, in(Duration.ofSeconds(5)))).isEqualTo(new Result.Failed(Failure.SIN_URL));
        assertThat(requests).isEmpty();
    }

    /** Un fallo de red (aquí, Meta que no contesta a tiempo) se reintenta una vez, y no más. */
    @Test
    void unaDescargaQueNoContestaSeCortaYSeReintentaUnaSolaVez() {
        settings = new MediaDownloadSettings(MAX_BYTES, Duration.ofSeconds(2), Duration.ofMillis(300), List.of("lookaside.fbsbx.com"));
        metaGivesUrl();
        routes.put(URL_PATH, exchange -> {
            sleep(1_500);
            bytes(exchange, 200, AUDIO);
        });
        long start = System.nanoTime();

        Result result = downloader().download(NORA, MEDIA, in(Duration.ofSeconds(10)));

        assertThat(result).isEqualTo(new Result.Failed(Failure.DESCARGA));
        assertThat(count(URL_PATH)).isEqualTo(2);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(1_400));
    }

    /** Un servidor que suelta el audio byte a byte no puede tener la atención esperando: lo corta el plazo. */
    @Test
    void unaDescargaAGoteoSeCortaAlAcabarElPlazo() {
        metaGivesUrl();
        routes.put(URL_PATH, exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream body = exchange.getResponseBody()) {
                for (int i = 0; i < 100; i++) {
                    body.write('x');
                    body.flush();
                    sleep(50);
                }
            } catch (IOException e) {
                // El cliente se ha ido.
            }
        });
        long start = System.nanoTime();

        Result result = downloader().download(NORA, MEDIA, in(Duration.ofMillis(500)));

        assertThat(result).isEqualTo(new Result.Failed(Failure.SIN_PLAZO));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(1_500));
        assertThat(count(URL_PATH)).as("sin plazo no hay reintento").isEqualTo(1);
    }

    @Test
    void conElPlazoYaAgotadoNiLoIntenta() {
        metaGivesUrl();

        assertThat(downloader().download(NORA, MEDIA, Instant.now().minusSeconds(1))).isEqualTo(new Result.Failed(Failure.SIN_PLAZO));
        assertThat(requests).isEmpty();
    }

    @Test
    void siMetaNoEstaLoIntentaDosVecesYFalla() {
        int port = server.getAddress().getPort();
        server.stop(0);
        WhatsAppMediaDownloader downloader = new WhatsAppMediaDownloader("http://127.0.0.1:" + port + "/v25.0",
                Map.of("1234567890", TOKEN), settings, allowed, Clock.systemUTC());

        assertThat(downloader.download(NORA, MEDIA, in(Duration.ofSeconds(5)))).isEqualTo(new Result.Failed(Failure.SIN_URL));
    }

    /** Por ningún camino, tampoco los de error, salen al log el token, el id del medio, la dirección o el audio. */
    @Test
    void ningunCaminoEscribeElTokenElIdLaDireccionNiElAudioEnElLog() throws IOException {
        pideLaDireccionConElIdYElNumeroYBajaElAudioConElToken();
        reset();
        trasDosFallosNoHayTercerIntento();
        reset();
        noSigueUnaRedireccion();
        reset();
        aUnDominioQueNoEsDeMetaNoLeMandaElToken();
        reset();
        siMetaNoDaLaDireccionNoSeReintenta();
        reset();
        siMetaDiceQuePesaMasDelTopeNoLoBaja();
        reset();
        conElPlazoYaAgotadoNiLoIntenta();

        String logs = String.join("\n", appender.list.stream()
                .map(event -> event.getFormattedMessage() + " " + (event.getThrowableProxy() == null ? ""
                        : event.getThrowableProxy().getMessage()))
                .toList());
        assertThat(logs).as("los fallos se registran").contains("descarga");
        assertThat(logs).doesNotContain("MARCA", MEDIA_ID, TOKEN, "/media/", "robo", "127.0.0.1", "mid=");
    }

    /** Entre un camino y otro, dentro del mismo test: el servidor es el mismo. */
    private void reset() {
        routes.clear();
        requests.clear();
        authorizations.clear();
    }

    private WhatsAppMediaDownloader downloader() {
        return new WhatsAppMediaDownloader(base() + "/v25.0", Map.of("1234567890", TOKEN), settings, allowed, Clock.systemUTC());
    }

    private void metaGivesUrl() {
        routes.put(META_ROUTE, exchange -> json(exchange, 200, "{\"messaging_product\": \"whatsapp\", \"url\": \""
                + base() + URL_PATH + "?mid=1\", \"mime_type\": \"audio/ogg\", \"sha256\": \"abc\", \"file_size\": \""
                + AUDIO.length + "\", \"id\": \"" + MEDIA_ID + "\"}"));
    }

    private String base() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private long count(String path) {
        return requests.stream().filter(request -> request.startsWith("GET " + path)).count();
    }

    private static Instant in(Duration duration) {
        return Instant.now().plus(duration);
    }

    private static HttpServer start(Map<String, HttpHandler> routes, List<String> requests, List<String> authorizations)
            throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable);
            thread.setDaemon(true);
            return thread;
        }));
        server.createContext("/", exchange -> {
            String query = exchange.getRequestURI().getRawQuery();
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath() + (query == null ? "" : "?" + query));
            authorizations.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            HttpHandler handler = routes.get(exchange.getRequestURI().getPath());
            if (handler == null) {
                bytes(exchange, 404, new byte[0]);
            } else {
                handler.handle(exchange);
            }
        });
        server.start();
        return server;
    }

    private static void json(HttpExchange exchange, int status, String body) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        bytes(exchange, status, body.getBytes(StandardCharsets.UTF_8));
    }

    private static void bytes(HttpExchange exchange, int status, byte[] body) throws IOException {
        try {
            exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
            if (body.length > 0) {
                exchange.getResponseBody().write(body);
            }
        } catch (IOException e) {
            // El cliente cortó antes de leerlo todo.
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
