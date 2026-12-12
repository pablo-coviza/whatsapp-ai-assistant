package com.pablocoviza.assistant.application.service;

import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.port.out.AiProviderException;
import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.settings.ChainSettings;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.AttemptResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.CircuitChanged;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.CircuitState;
import com.pablocoviza.assistant.domain.model.AiRequest;
import com.pablocoviza.assistant.domain.model.AiResponse;
import com.pablocoviza.assistant.domain.model.AiStopReason;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig.SlidingWindowType;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Prueba los proveedores en orden y devuelve la primera respuesta buena.
 * El primero se reintenta según ChainSettings; los demás, una vez. Cada
 * proveedor tiene su circuito: tras N fallos seguidos se salta durante un
 * tiempo sin esperar a su timeout. Devuelve cada intento para la telemetría
 * y emite los cambios de estado de cada circuito.
 *
 * <p>El circuito es de toda la aplicación (todos los negocios y el chat web),
 * así que solo cuentan los fallos que dicen que el proveedor está mal: tiempo
 * agotado, límite, error del servidor o error sin clasificar. Que el modelo
 * rechace un mensaje o conteste vacío depende del texto de un contacto, no de
 * la salud del proveedor: no abre el circuito (si no, un solo contacto podría
 * apagar la IA de todos) y el rechazo tampoco se reintenta en el mismo
 * proveedor, porque dará lo mismo; se pasa al siguiente.
 */
public class AiProviderChain {

    private static final Logger log = LoggerFactory.getLogger(AiProviderChain.class);
    /**
     * Lo menos que tiene que quedar hasta el límite para empezar un intento (generateUntil): las llamadas del chat de
     * la web tardan de 1,2 a 2,5 s (medido en producción el 1/12/2026).
     */
    static final Duration MIN_ATTEMPT = Duration.ofSeconds(2);

    private final List<Link> links;
    private final Duration requestTimeout;
    private final Clock clock;

    public AiProviderChain(List<AiProvider> providers, ChainSettings settings, Clock clock, AttentionTelemetry telemetry) {
        if (providers.isEmpty()) {
            throw new IllegalArgumentException("La cadena necesita al menos un proveedor");
        }
        this.requestTimeout = settings.requestTimeout();
        this.clock = clock;
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .slidingWindow(settings.failuresToOpen(), settings.failuresToOpen(), SlidingWindowType.COUNT_BASED)
                .failureRateThreshold(100f)
                .recordException(AiProviderChain::opensCircuit)
                .waitDurationInOpenState(settings.openDuration())
                .permittedNumberOfCallsInHalfOpenState(1)
                .clock(clock)
                .build();
        this.links = IntStream.range(0, providers.size())
                .mapToObj(i -> new Link(
                        providers.get(i),
                        CircuitBreaker.of(providers.get(i).name(), config),
                        i == 0 ? 1 + settings.retriesFirstProvider() : 1))
                .toList();
        links.forEach(link -> link.breaker().getEventPublisher().onStateTransition(event -> telemetry.record(
                new CircuitChanged(link.provider().name(),
                        stateOf(event.getStateTransition().getFromState()),
                        stateOf(event.getStateTransition().getToState())))));
    }

    /** Si este fallo cuenta contra la salud del proveedor; el resto se anota en el circuito como llamada atendida. */
    private static boolean opensCircuit(Throwable failure) {
        if (!(failure instanceof AiProviderException provider)) {
            return true;
        }
        return switch (provider.kind()) {
            case TIMEOUT, LIMITE, ERROR_SERVIDOR, ERROR -> true;
            case ERROR_CLIENTE, RECHAZO, VACIA -> false;
        };
    }

    private static boolean refusal(RuntimeException failure) {
        return failure instanceof AiProviderException provider && provider.kind() == AiProviderException.Kind.RECHAZO;
    }

    private static CircuitState stateOf(CircuitBreaker.State state) {
        return switch (state) {
            case CLOSED -> CircuitState.CERRADO;
            case OPEN -> CircuitState.ABIERTO;
            case HALF_OPEN -> CircuitState.SEMIABIERTO;
            case DISABLED -> CircuitState.DESACTIVADO;
            case METRICS_ONLY -> CircuitState.SOLO_METRICAS;
            case FORCED_OPEN -> CircuitState.FORZADO_ABIERTO;
        };
    }

    /** Sin plazo total: todos los intentos que toquen. */
    public ChainOutcome generate(AiRequest request) {
        return generate(request, null);
    }

    /**
     * Con un plazo total (deadline): la primera llamada se hace siempre (si no, un plazo igual al timeout de una llamada
     * no dejaría contestar nunca: con un reloj de verdad siempre ha pasado algo); a partir de ahí no se empieza un
     * intento si, con lo que espera cada llamada (requestTimeout), no cabría en el plazo. Así la cadena entera cabe en
     * un tiempo razonable para el cliente de WhatsApp (25 s: tres intentos agotados) aunque fallen todos los
     * proveedores con su timeout (revisión del 29/10/2026, resiliencia). El intento que está en marcha no se corta: su
     * propio timeout lo para. El chat de la web, que tiene detrás los 10 s de Cloud Run, usa generateUntil desde el
     * 1/12/2026.
     */
    public ChainOutcome generate(AiRequest request, Duration deadline) {
        return run(request, deadline, null);
    }

    /**
     * Con un límite de reloj (limit), para quien tiene detrás un corte que no perdona: el chat de la web, con los 10 s de
     * Cloud Run contados desde que llega el mensaje, no desde que empieza la cadena. Cada llamada espera como mucho lo
     * que queda hasta el límite (y nunca más que requestTimeout), y no se empieza un intento al que le quede menos de
     * MIN_ATTEMPT: no acabaría, y el proveedor puede cobrar lo que genere. Aquí no hay primera llamada segura: con el
     * límite encima no se llama a nadie y la cadena acaba sin intentos (1/12/2026: antes, cada llamada a la cadena
     * tenía su plazo entero, y con lo que tardaban las cuotas y una regeneración la respuesta pasaba de los 10 s).
     */
    public ChainOutcome generateUntil(AiRequest request, Instant limit) {
        return run(request, null, Objects.requireNonNull(limit, "limit"));
    }

    private ChainOutcome run(AiRequest request, Duration deadline, Instant limit) {
        Instant started = clock.instant();
        List<ChainOutcome.Attempt> attempts = new ArrayList<>();
        boolean called = false;
        for (int index = 0; index < links.size(); index++) {
            Link link = links.get(index);
            for (int attempt = 1; attempt <= link.attempts(); attempt++) {
                if (deadline != null && called
                        && Duration.between(started, clock.instant()).plus(requestTimeout).compareTo(deadline) > 0) {
                    log.warn("Proveedor {}: no hay plazo para otro intento ({} de {}); la cadena para",
                            link.provider().name(), attempt, link.attempts());
                    return new ChainOutcome(Optional.empty(), attempts);
                }
                Duration timeout = null;
                if (limit != null) {
                    Duration left = Duration.between(clock.instant(), limit);
                    if (left.compareTo(MIN_ATTEMPT) < 0) {
                        log.warn("Proveedor {}: no queda plazo para el intento {} de {}; la cadena para",
                                link.provider().name(), attempt, link.attempts());
                        return new ChainOutcome(Optional.empty(), attempts);
                    }
                    timeout = left.compareTo(requestTimeout) < 0 ? left : requestTimeout;
                }
                if (!link.breaker().tryAcquirePermission()) {
                    log.warn("Proveedor {} con el circuito abierto, se salta", link.provider().name());
                    attempts.add(attempt(link, index, attempt, AttemptResult.CIRCUITO_ABIERTO, 0, null));
                    break;
                }
                long start = System.nanoTime();
                called = true;
                try {
                    AiResponse response = timeout == null
                            ? link.provider().generate(request)
                            : link.provider().generate(request, timeout);
                    long elapsed = System.nanoTime() - start;
                    link.breaker().onSuccess(elapsed, TimeUnit.NANOSECONDS);
                    AttemptResult result = response.stopReason() == AiStopReason.MAX_TOKENS
                            ? AttemptResult.MAX_TOKENS : AttemptResult.OK;
                    attempts.add(attempt(link, index, attempt, result, elapsed, response));
                    return new ChainOutcome(Optional.of(response), attempts);
                } catch (RuntimeException e) {
                    long elapsed = System.nanoTime() - start;
                    link.breaker().onError(elapsed, TimeUnit.NANOSECONDS, e);
                    attempts.add(attempt(link, index, attempt, resultOf(e), elapsed, null));
                    log.warn("Proveedor {} falló (intento {} de {}): {}",
                            link.provider().name(), attempt, link.attempts(), describe(e));
                    if (refusal(e)) {
                        break; // el mismo texto daría el mismo rechazo: se pasa al siguiente proveedor
                    }
                }
            }
        }
        log.error("Han fallado todos los proveedores de IA");
        return new ChainOutcome(Optional.empty(), attempts);
    }

    private static ChainOutcome.Attempt attempt(
            Link link, int index, int attempt, AttemptResult result, long elapsedNanos, AiResponse response) {
        AiProvider provider = link.provider();
        return new ChainOutcome.Attempt(provider.name(), provider.model(), provider.effort(), provider.reasoning(),
                index + 1, attempt, result, TimeUnit.NANOSECONDS.toMillis(elapsedNanos), response);
    }

    /**
     * Qué decir del fallo en el log: el mensaje propio de AiProviderException (el proveedor y el código HTTP, por ejemplo
     * «claude-bedrock: error HTTP 403»; nunca lleva texto del cliente ni el cuerpo de la respuesta) más la clase de su
     * causa, si la hay (con «error en la llamada» o «sin respuesta a tiempo» es lo que distingue un fallo de STS de uno
     * de red), y, de cualquier otra excepción, solo su clase: su mensaje podría llevar texto. El 1/11/2026 el log decía
     * «AiProviderException» y hubo que adivinar el código.
     */
    private static String describe(RuntimeException e) {
        if (!(e instanceof AiProviderException)) {
            return e.getClass().getSimpleName();
        }
        Throwable cause = e.getCause();
        return cause == null ? e.getMessage() : e.getMessage() + " (" + cause.getClass().getSimpleName() + ")";
    }

    private static AttemptResult resultOf(RuntimeException e) {
        if (!(e instanceof AiProviderException failure)) {
            return AttemptResult.ERROR;
        }
        return switch (failure.kind()) {
            case TIMEOUT -> AttemptResult.TIMEOUT;
            case LIMITE -> AttemptResult.LIMITE;
            case ERROR_SERVIDOR -> AttemptResult.ERROR_SERVIDOR;
            case ERROR_CLIENTE -> AttemptResult.ERROR_CLIENTE;
            case RECHAZO -> AttemptResult.RECHAZO;
            case VACIA -> AttemptResult.VACIA;
            case ERROR -> AttemptResult.ERROR;
        };
    }

    CircuitBreaker.State stateOf(String providerName) {
        return links.stream()
                .filter(link -> link.provider().name().equals(providerName))
                .findFirst()
                .orElseThrow()
                .breaker()
                .getState();
    }

    private record Link(AiProvider provider, CircuitBreaker breaker, int attempts) {
    }
}
