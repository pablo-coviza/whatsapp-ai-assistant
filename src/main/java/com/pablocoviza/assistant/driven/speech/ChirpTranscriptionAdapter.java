package com.pablocoviza.assistant.driven.speech;

import com.pablocoviza.assistant.application.port.out.TranscriptionPort;
import com.pablocoviza.assistant.application.service.SafeErrors;
import com.pablocoviza.assistant.domain.model.AudioClip;
import com.pablocoviza.assistant.domain.model.Transcript;
import com.pablocoviza.assistant.driven.gcp.GoogleAccessTokens;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Transcribe con Chirp 3 por REST, en el modo directo (Recognize) de Speech-to-Text V2 y en la multirregión eu:
 * POST /v2/projects/{proyecto}/locations/eu/recognizers/_:recognize, con el token de la cuenta de servicio de la
 * aplicación (docs/voz/01-hechos.md, apartados 4 y 12). El audio viaja en base64 dentro del JSON, y no se guarda.
 *
 * <p>Un error del servidor (5xx) o una llamada sin respuesta se reintentan una vez, si queda plazo; un 4xx, no. Las
 * llamadas que salieron y se quedaron sin respuesta se cuentan aparte: puede que Google las cobre. No se siguen
 * redirecciones. En el log queda el motivo y el estado HTTP: nunca el token, el audio, el texto ni el cuerpo de una
 * respuesta.
 */
public class ChirpTranscriptionAdapter implements TranscriptionPort {

    private static final Logger log = LoggerFactory.getLogger(ChirpTranscriptionAdapter.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_ATTEMPTS = 2;
    /** El modo directo no admite más de 1 minuto ni de 10 MB (docs/voz/01-hechos.md, apartado 4). */
    private static final Duration MAX_DURATION = Duration.ofSeconds(60);
    /** Lo que se cuenta cuando Google no dice cuánto ha facturado: lo más que dura un audio de una llamada. */
    private static final int MAX_BILLED_SECONDS = 60;
    private static final int MAX_BYTES = 10_000_000;

    private final HttpClient client;
    private final URI endpoint;
    private final ChirpSettings settings;
    private final GoogleAccessTokens tokens;
    private final Clock clock;

    public ChirpTranscriptionAdapter(ChirpSettings settings, GoogleAccessTokens tokens, Clock clock) {
        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        this.endpoint = URI.create(settings.baseUrl() + "/v2/projects/" + settings.project()
                + "/locations/eu/recognizers/_:recognize");
        this.settings = settings;
        this.tokens = tokens;
        this.clock = clock;
    }

    @Override
    public Result transcribe(AudioClip audio, Instant deadline) {
        if (audio.duration().compareTo(MAX_DURATION) > 0 || audio.bytes().length > MAX_BYTES) {
            log.warn("La transcripción ha fallado: motivo=no_cabe_en_una_llamada");
            return new Result.Failed(Failure.ERROR, 0);
        }
        String body;
        String token;
        try {
            body = JSON.writeValueAsString(Map.of(
                    "config", Map.of("autoDecodingConfig", Map.of(), "model", "chirp_3", "languageCodes", settings.languages()),
                    "content", Base64.getEncoder().encodeToString(audio.bytes())));
            token = tokens.token();
        } catch (RuntimeException e) {
            log.warn("La transcripción ha fallado: motivo=sin_token_o_sin_peticion {}", SafeErrors.describe(e));
            return new Result.Failed(Failure.ERROR, 0);
        }
        int unanswered = 0;
        Failure failure = Failure.SIN_PLAZO;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            Duration left = Duration.between(clock.instant(), deadline);
            Duration budget = left.compareTo(settings.timeout()) < 0 ? left : settings.timeout();
            if (!budget.isPositive()) {
                break;
            }
            Call call = post(body, token, budget);
            if (call.unanswered()) {
                unanswered++;
                failure = Failure.SIN_RESPUESTA;
                log.warn("La transcripción ha fallado: motivo=sin_respuesta intento={}", attempt);
                if (Thread.currentThread().isInterrupted()) {
                    // Han parado el hilo (la instancia se apaga): otro intento sería otra llamada con el audio, cancelada
                    // al momento y contada como cobrable.
                    break;
                }
                continue;
            }
            if (call.status() == 200) {
                Transcript transcript = transcript(call.body(), audio);
                if (transcript != null) {
                    return new Result.Transcribed(transcript, unanswered);
                }
                // Google contestó 200: puede haberlo cobrado, así que cuenta como una llamada sin respuesta.
                log.warn("La transcripción ha fallado: motivo=respuesta_ilegible");
                return new Result.Failed(Failure.ERROR, unanswered + 1);
            }
            failure = Failure.ERROR;
            // estado 0: no se llegó a conectar. Como un 5xx, se reintenta una vez.
            log.warn("La transcripción ha fallado: motivo=estado_{} intento={}", call.status(), attempt);
            if (call.status() >= 400 && call.status() < 500 || call.status() >= 300 && call.status() < 400) {
                break;
            }
        }
        return new Result.Failed(failure, unanswered);
    }

    /** Una llamada. status 0 si no se llegó a conectar; unanswered si salió y no hubo respuesta a tiempo. */
    private Call post(String body, String token, Duration budget) {
        CompletableFuture<HttpResponse<String>> call;
        try {
            HttpRequest request = HttpRequest.newBuilder(endpoint)
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/json; charset=utf-8")
                    .timeout(budget).build();
            call = client.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            log.warn("La transcripción ha fallado al preparar la llamada: {}", SafeErrors.describe(e));
            return new Call(0, null, false);
        }
        try {
            HttpResponse<String> response = call.get(budget.toNanos(), TimeUnit.NANOSECONDS);
            return new Call(response.statusCode(), response.body(), false);
        } catch (ExecutionException e) {
            call.cancel(true);
            return new Call(0, null, !neverConnected(e));
        } catch (TimeoutException e) {
            call.cancel(true);
            return new Call(0, null, true);
        } catch (InterruptedException e) {
            call.cancel(true);
            Thread.currentThread().interrupt();
            return new Call(0, null, true);
        }
    }

    /** Si la llamada no llegó a salir (no hubo conexión), no hay nada que Google pueda cobrar. */
    private static boolean neverConnected(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof ConnectException || t instanceof HttpConnectTimeoutException
                    || t instanceof UnresolvedAddressException) {
                return true;
            }
        }
        return false;
    }

    /** El texto de todos los trozos, el primer idioma que venga y los segundos facturados, hacia arriba. */
    private static Transcript transcript(String body, AudioClip audio) {
        try {
            JsonNode json = JSON.readTree(body);
            if (!json.isObject()) {
                return null;
            }
            StringBuilder text = new StringBuilder();
            String language = null;
            for (JsonNode result : json.path("results")) {
                text.append(result.path("alternatives").path(0).path("transcript").asString(""));
                String code = result.path("languageCode").asString("");
                if (language == null && code.matches("[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8}){0,2}")) {
                    language = code.toLowerCase(Locale.ROOT);
                }
            }
            return new Transcript(text.toString().strip(), language,
                    billedSeconds(json.path("metadata").path("totalBilledDuration").asString("")));
        } catch (JacksonException e) {
            return null;
        }
    }

    /**
     * «3.500s» son 4 segundos: Google cobra por segundo, hacia arriba. Si no viene, o no se entiende, lo más que cabe
     * en una llamada: la duración leída del fichero la escribe quien lo manda y puede mentir a la baja.
     */
    private static int billedSeconds(String billed) {
        if (billed.matches("[0-9]{1,6}(\\.[0-9]{1,9})?s")) {
            return (int) Math.ceil(Double.parseDouble(billed.substring(0, billed.length() - 1)));
        }
        return MAX_BILLED_SECONDS;
    }

    private record Call(int status, String body, boolean unanswered) {
    }
}
