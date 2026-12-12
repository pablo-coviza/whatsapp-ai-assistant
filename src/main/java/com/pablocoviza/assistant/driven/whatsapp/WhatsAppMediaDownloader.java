package com.pablocoviza.assistant.driven.whatsapp;

import com.pablocoviza.assistant.application.port.out.MediaDownloader;
import com.pablocoviza.assistant.application.service.SafeErrors;
import com.pablocoviza.assistant.application.settings.MediaDownloadSettings;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.MediaRef;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Baja un audio de la Cloud API de WhatsApp en dos llamadas (docs/voz/01-hechos.md, apartado 2): GET /{media-id}
 * devuelve una dirección que vale 5 minutos, y esa dirección da el fichero. Las dos con el token del número.
 *
 * <p>Lo que protege: el audio solo va a memoria y con un tope de bytes (lo que diga file_size no basta: la descarga
 * se corta al pasarlo); el token solo se manda a la Graph API y a las direcciones que acepta allowedUrl; no se
 * siguen redirecciones; y cada llamada tiene su espera y no pasa del plazo de la etapa, tampoco si el servidor
 * suelta los bytes a goteo. Se reintenta una vez, y solo si la dirección da 404 (se pide otra) o falla la red. En
 * el log queda el paso y el motivo: nunca el id del medio, la dirección, el token ni el cuerpo de una respuesta.
 */
public class WhatsAppMediaDownloader implements MediaDownloader {

    private static final Logger log = LoggerFactory.getLogger(WhatsAppMediaDownloader.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_ATTEMPTS = 2;
    /** La respuesta de GET /{media-id} son unos cientos de bytes. */
    private static final int MAX_URL_RESPONSE_BYTES = 16 * 1024;

    private final HttpClient client;
    private final String apiBaseUrl;
    private final Map<String, String> accessTokens;
    private final MediaDownloadSettings settings;
    private final Predicate<URI> allowedUrl;
    private final Clock clock;

    /** En producción allowedUrl es MetaMediaUrls::allowed con los dominios de settings. */
    public WhatsAppMediaDownloader(String apiBaseUrl, Map<String, String> accessTokens, MediaDownloadSettings settings,
            Predicate<URI> allowedUrl, Clock clock) {
        this.client = HttpClient.newBuilder().connectTimeout(settings.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER).build();
        this.apiBaseUrl = apiBaseUrl;
        this.accessTokens = Map.copyOf(accessTokens);
        this.settings = settings;
        this.allowedUrl = allowedUrl;
        this.clock = clock;
    }

    @Override
    public Result download(Business business, MediaRef media, Instant deadline) {
        String token = accessTokens.get(business.phoneNumberId());
        if (token == null) {
            log.warn("La descarga de un medio ha fallado: paso=token motivo=sin_token negocio={}", business.id().value());
            return new Result.Failed(Failure.SIN_URL);
        }
        Attempt attempt = attempt(business, media, token, deadline);
        for (int i = 1; i < MAX_ATTEMPTS && attempt.retry(); i++) {
            attempt = attempt(business, media, token, deadline);
        }
        return attempt.result();
    }

    /** Un intento entero: pedir la dirección y bajarla. retry: si merece otro intento. */
    private Attempt attempt(Business business, MediaRef media, String token, Instant deadline) {
        URI lookup;
        try {
            lookup = URI.create(apiBaseUrl + "/" + media.id() + "?phone_number_id="
                    + URLEncoder.encode(business.phoneNumberId(), StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            return failed("url", "base_no_valida", Failure.SIN_URL, false);
        }
        Fetched found = get(lookup, token, MAX_URL_RESPONSE_BYTES, deadline);
        if (found.problem() != null) {
            return found.problem() == Problem.SIN_PLAZO ? failed("url", "plazo", Failure.SIN_PLAZO, false)
                    : failed("url", "red", Failure.SIN_URL, true);
        }
        if (found.status() != 200 || found.tooLarge()) {
            return failed("url", "estado_" + found.status(), Failure.SIN_URL, false);
        }
        URI url;
        long declaredSize;
        try {
            JsonNode json = JSON.readTree(found.body());
            url = URI.create(json.path("url").asString(""));
            declaredSize = json.path("file_size").asLong(-1);
        } catch (JacksonException | IllegalArgumentException e) {
            return failed("url", "respuesta_ilegible", Failure.SIN_URL, false);
        }
        if (!url.isAbsolute() || url.getHost() == null) {
            return failed("url", "sin_direccion", Failure.SIN_URL, false);
        }
        if (declaredSize > settings.maxBytes()) {
            return new Attempt(new Result.TooLarge(), false);
        }
        if (!allowedUrl.test(url)) {
            return failed("url", "dominio_" + MetaMediaUrls.domainForLog(url), Failure.URL_NO_ADMITIDA, false);
        }
        Fetched file = get(url, token, settings.maxBytes(), deadline);
        if (file.problem() != null) {
            return file.problem() == Problem.SIN_PLAZO ? failed("descarga", "plazo", Failure.SIN_PLAZO, false)
                    : failed("descarga", "red", Failure.DESCARGA, true);
        }
        if (file.status() != 200) {
            return failed("descarga", "estado_" + file.status(), Failure.DESCARGA, file.status() == 404);
        }
        return new Attempt(file.tooLarge() ? new Result.TooLarge() : new Result.Downloaded(file.body()), false);
    }

    private static Attempt failed(String step, String reason, Failure failure, boolean retry) {
        log.warn("La descarga de un medio ha fallado: paso={} motivo={}", step, reason);
        return new Attempt(new Result.Failed(failure), retry);
    }

    /** Una llamada GET con el token, con su espera, sin pasar del plazo y sin leer más de maxBytes. */
    private Fetched get(URI uri, String token, int maxBytes, Instant deadline) {
        Duration left = Duration.between(clock.instant(), deadline);
        Duration budget = left.compareTo(settings.readTimeout()) < 0 ? left : settings.readTimeout();
        if (!budget.isPositive()) {
            return Fetched.problem(Problem.SIN_PLAZO);
        }
        CompletableFuture<HttpResponse<Capped>> call;
        try {
            HttpRequest request = HttpRequest.newBuilder(uri).GET().header("Authorization", "Bearer " + token)
                    .timeout(budget).build();
            call = client.sendAsync(request, info -> new CappedSubscriber(maxBytes));
        } catch (RuntimeException e) {
            log.warn("La descarga de un medio ha fallado al preparar la llamada: {}", SafeErrors.describe(e));
            return Fetched.problem(Problem.RED);
        }
        try {
            HttpResponse<Capped> response = call.get(budget.toNanos(), TimeUnit.NANOSECONDS);
            return new Fetched(response.statusCode(), response.body().bytes(), response.body().tooLarge(), null);
        } catch (TimeoutException | ExecutionException e) {
            // Cancelar corta la conexión: el servidor no sigue mandando un audio que ya no se va a leer.
            call.cancel(true);
            return Fetched.problem(clock.instant().isBefore(deadline) ? Problem.RED : Problem.SIN_PLAZO);
        } catch (InterruptedException e) {
            call.cancel(true);
            Thread.currentThread().interrupt();
            return Fetched.problem(Problem.SIN_PLAZO);
        }
    }

    private enum Problem { RED, SIN_PLAZO }

    private record Attempt(Result result, boolean retry) {
    }

    /** Lo que volvió de una llamada: el estado y el cuerpo (hasta el tope), o por qué no hubo respuesta. */
    private record Fetched(int status, byte[] body, boolean tooLarge, Problem problem) {

        static Fetched problem(Problem problem) {
            return new Fetched(0, null, false, problem);
        }
    }

    private record Capped(byte[] bytes, boolean tooLarge) {
    }

    /** Junta el cuerpo en memoria y deja de leer en cuanto pasa del tope. */
    private static final class CappedSubscriber implements HttpResponse.BodySubscriber<Capped> {

        private final CompletableFuture<Capped> result = new CompletableFuture<>();
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private final int maxBytes;
        private Flow.Subscription subscription;

        private CappedSubscriber(int maxBytes) {
            this.maxBytes = maxBytes;
        }

        @Override
        public CompletionStage<Capped> getBody() {
            return result;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(List<ByteBuffer> chunks) {
            if (result.isDone()) {
                return;
            }
            for (ByteBuffer chunk : chunks) {
                if (buffer.size() + chunk.remaining() > maxBytes) {
                    subscription.cancel();
                    result.complete(new Capped(null, true));
                    return;
                }
                byte[] bytes = new byte[chunk.remaining()];
                chunk.get(bytes);
                buffer.writeBytes(bytes);
            }
        }

        @Override
        public void onError(Throwable error) {
            result.completeExceptionally(error);
        }

        @Override
        public void onComplete() {
            result.complete(new Capped(buffer.toByteArray(), false));
        }
    }
}
