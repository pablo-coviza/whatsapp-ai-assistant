package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.port.out.AiProviderException;
import com.pablocoviza.assistant.application.port.out.AiProviderException.Kind;
import com.pablocoviza.assistant.application.settings.ChainSettings;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.AttemptResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.CircuitChanged;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.CircuitState;
import com.pablocoviza.assistant.domain.model.AiRequest;
import com.pablocoviza.assistant.domain.model.AiResponse;
import com.pablocoviza.assistant.domain.model.TokenUsage;
import com.pablocoviza.assistant.support.FakeAiProvider;
import com.pablocoviza.assistant.support.FakeTelemetry;
import com.pablocoviza.assistant.support.MutableClock;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class AiProviderChainTest {

    private static final AiRequest REQUEST = new AiRequest("instrucciones", "¿Tenéis hueco mañana?", 300);
    private static final ChainSettings SETTINGS = new ChainSettings(1, 3, Duration.ofMinutes(5));

    private final FakeTelemetry telemetry = new FakeTelemetry();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-10-14T10:00:00Z"), ZoneId.of("Europe/Madrid"));

    @Test
    void contestaElPrimeroSiFunciona() {
        FakeAiProvider first = new FakeAiProvider("claude-vertex");
        FakeAiProvider second = new FakeAiProvider("gemini-vertex");

        Optional<AiResponse> response = chain(first, second).generate(REQUEST).response();

        assertThat(response).map(AiResponse::provider).contains("claude-vertex");
        assertThat(second.calls()).isZero();
    }

    @Test
    void reintentaElPrimeroUnaVezAntesDePasarAlSiguiente() {
        FakeAiProvider first = new FakeAiProvider("claude-vertex").thenFail().thenSucceed();
        FakeAiProvider second = new FakeAiProvider("gemini-vertex");

        Optional<AiResponse> response = chain(first, second).generate(REQUEST).response();

        assertThat(response).map(AiResponse::provider).contains("claude-vertex");
        assertThat(first.calls()).isEqualTo(2);
        assertThat(second.calls()).isZero();
    }

    @Test
    void pasaAlSiguienteCuandoElPrimeroFallaTrasElReintento() {
        FakeAiProvider first = new FakeAiProvider("claude-vertex").failing();
        FakeAiProvider second = new FakeAiProvider("gemini-vertex");

        Optional<AiResponse> response = chain(first, second).generate(REQUEST).response();

        assertThat(response).map(AiResponse::provider).contains("gemini-vertex");
        assertThat(first.calls()).isEqualTo(2);
    }

    @Test
    void losDemasNoSeReintentan() {
        FakeAiProvider first = new FakeAiProvider("claude-vertex").failing();
        FakeAiProvider second = new FakeAiProvider("gemini-vertex").failing();
        FakeAiProvider third = new FakeAiProvider("claude-bedrock");

        Optional<AiResponse> response = chain(first, second, third).generate(REQUEST).response();

        assertThat(response).map(AiResponse::provider).contains("claude-bedrock");
        assertThat(second.calls()).isEqualTo(1);
    }

    @Test
    void devuelveVacioSiFallanTodos() {
        FakeAiProvider first = new FakeAiProvider("claude-vertex").failing();
        FakeAiProvider second = new FakeAiProvider("gemini-vertex").failing();

        assertThat(chain(first, second).generate(REQUEST).response()).isEmpty();
    }

    @Test
    void abreElCircuitoTrasTresFallosSeguidosYSaltaElProveedor() {
        FakeAiProvider first = new FakeAiProvider("claude-vertex").failing();
        FakeAiProvider second = new FakeAiProvider("gemini-vertex");
        AiProviderChain chain = chain(first, second);

        chain.generate(REQUEST); // 2 fallos (intento y reintento)
        chain.generate(REQUEST); // 3.er fallo: se abre; el 4.º intento ya no se hace
        int callsWhenOpened = first.calls();
        chain.generate(REQUEST);

        assertThat(callsWhenOpened).isEqualTo(3);
        assertThat(chain.stateOf("claude-vertex")).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(first.calls()).isEqualTo(3);
        assertThat(second.calls()).isEqualTo(3);
    }

    @Test
    void vuelveAProbarElProveedorCuandoPasaElTiempoAbierto() {
        FakeAiProvider first = new FakeAiProvider("claude-vertex")
                .thenFail().thenFail().thenFail().thenSucceed();
        FakeAiProvider second = new FakeAiProvider("gemini-vertex");
        AiProviderChain chain = chain(first, second);
        chain.generate(REQUEST);
        chain.generate(REQUEST);
        assertThat(chain.stateOf("claude-vertex")).isEqualTo(CircuitBreaker.State.OPEN);

        clock.advance(Duration.ofMinutes(5).plusSeconds(1));
        Optional<AiResponse> response = chain.generate(REQUEST).response();

        assertThat(response).map(AiResponse::provider).contains("claude-vertex");
        assertThat(chain.stateOf("claude-vertex")).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void unExitoEntreFallosNoAbreElCircuito() {
        FakeAiProvider first = new FakeAiProvider("claude-vertex")
                .thenFail().thenSucceed().thenFail().thenSucceed();
        FakeAiProvider second = new FakeAiProvider("gemini-vertex");
        AiProviderChain chain = chain(first, second);

        chain.generate(REQUEST);
        chain.generate(REQUEST);

        assertThat(chain.stateOf("claude-vertex")).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(second.calls()).isZero();
    }

    @Test
    void cuentaCadaIntentoConSuEslabonYResultado() {
        FakeAiProvider first = new FakeAiProvider("claude-vertex").failing();
        FakeAiProvider second = new FakeAiProvider("gemini-vertex");

        ChainOutcome outcome = chain(first, second).generate(REQUEST);

        assertThat(outcome.attempts())
                .extracting(ChainOutcome.Attempt::provider, ChainOutcome.Attempt::link,
                        ChainOutcome.Attempt::attempt, ChainOutcome.Attempt::result)
                .containsExactly(
                        tuple("claude-vertex", 1, 1, AttemptResult.ERROR),
                        tuple("claude-vertex", 1, 2, AttemptResult.ERROR),
                        tuple("gemini-vertex", 2, 1, AttemptResult.OK));
        assertThat(outcome.answeringLink()).isEqualTo(2);
        assertThat(outcome.attempts().getLast().model()).isEqualTo("modelo-de-prueba");
    }

    @Test
    void conElCircuitoAbiertoAnotaElIntentoSaltadoYElCambioDeEstado() {
        FakeAiProvider first = new FakeAiProvider("claude-vertex").failing();
        FakeAiProvider second = new FakeAiProvider("gemini-vertex");
        AiProviderChain chain = chain(first, second);
        chain.generate(REQUEST);
        chain.generate(REQUEST);

        ChainOutcome outcome = chain.generate(REQUEST);

        assertThat(outcome.attempts()).extracting(ChainOutcome.Attempt::result)
                .containsExactly(AttemptResult.CIRCUITO_ABIERTO, AttemptResult.OK);
        assertThat(outcome.attempts().getFirst().latencyMs()).isZero();
        assertThat(first.calls()).isEqualTo(3);
        assertThat(telemetry.of(CircuitChanged.class))
                .containsExactly(new CircuitChanged("claude-vertex", CircuitState.CERRADO, CircuitState.ABIERTO));
    }

    @Test
    void variosRechazosSeguidosNoAbrenElCircuito() {
        // Un contacto cuyo texto rechaza el modelo no puede apagar la IA de los demás.
        FakeAiProvider first = new FakeAiProvider("claude-vertex").failingWith(Kind.RECHAZO);
        FakeAiProvider second = new FakeAiProvider("gemini-vertex").failingWith(Kind.RECHAZO);
        AiProviderChain chain = chain(first, second);

        for (int i = 0; i < 6; i++) {
            assertThat(chain.generate(REQUEST).response()).isEmpty();
        }

        assertThat(chain.stateOf("claude-vertex")).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(chain.stateOf("gemini-vertex")).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(telemetry.of(CircuitChanged.class)).isEmpty();
        assertThat(first.calls()).isEqualTo(6);
    }

    @Test
    void unRechazoNoSeReintentaEnElPrimeroYPasaAlSiguiente() {
        FakeAiProvider first = new FakeAiProvider("claude-vertex").failingWith(Kind.RECHAZO);
        FakeAiProvider second = new FakeAiProvider("gemini-vertex");

        ChainOutcome outcome = chain(first, second).generate(REQUEST);

        assertThat(first.calls()).isEqualTo(1);
        assertThat(outcome.response()).map(AiResponse::provider).contains("gemini-vertex");
        assertThat(outcome.attempts()).extracting(ChainOutcome.Attempt::provider, ChainOutcome.Attempt::result)
                .containsExactly(tuple("claude-vertex", AttemptResult.RECHAZO), tuple("gemini-vertex", AttemptResult.OK));
    }

    @Test
    void unaRespuestaVaciaTampocoAbreElCircuito() {
        FakeAiProvider first = new FakeAiProvider("claude-vertex").failingWith(Kind.VACIA);
        FakeAiProvider second = new FakeAiProvider("gemini-vertex");
        AiProviderChain chain = chain(first, second);

        for (int i = 0; i < 6; i++) {
            chain.generate(REQUEST);
        }

        assertThat(chain.stateOf("claude-vertex")).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(first.calls()).isEqualTo(12); // la respuesta vacía sí se reintenta una vez
    }

    @Test
    void unRechazoEnMedioDeFallosRealesNoCuentaComoFallo() {
        // Fallo real, rechazo, fallo real: el rechazo es una llamada atendida y no suma, así que no llegan a 3 fallos.
        FakeAiProvider first = new FakeAiProvider("claude-vertex")
                .thenFail().thenFailWith(Kind.RECHAZO).thenFail();
        FakeAiProvider second = new FakeAiProvider("gemini-vertex");
        AiProviderChain chain = chain(first, second);

        chain.generate(REQUEST);
        chain.generate(REQUEST);

        assertThat(chain.stateOf("claude-vertex")).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void tiempoAgotadoLimiteErrorDelServidorYErrorSiAbrenElCircuito() {
        for (Kind kind : List.of(Kind.TIMEOUT, Kind.LIMITE, Kind.ERROR_SERVIDOR, Kind.ERROR)) {
            FakeAiProvider first = new FakeAiProvider("claude-vertex").failingWith(kind);
            AiProviderChain chain = chain(first, new FakeAiProvider("gemini-vertex"));

            chain.generate(REQUEST);
            chain.generate(REQUEST);

            assertThat(chain.stateOf("claude-vertex")).as("circuito tras %s", kind).isEqualTo(CircuitBreaker.State.OPEN);
        }
    }

    /**
     * El log de un fallo dice lo que el adaptador puso en AiProviderException (proveedor y código HTTP, o la clase de la
     * causa) y, de cualquier otra excepción, solo la clase: su mensaje podría llevar el texto del cliente. El 1/11/2026 el
     * log decía «AiProviderException» y hubo que adivinar el 403.
     */
    @Test
    void elLogDelFalloLlevaElMensajePropioYNuncaElDeOtraExcepcion() {
        AiProvider conCodigo = failingWith(new AiProviderException(Kind.ERROR_CLIENTE, "claude-bedrock: error HTTP 403"));
        AiProvider conCausa = failingWith(new AiProviderException(Kind.ERROR, "claude-bedrock: error en la llamada",
                new IllegalStateException("No se pudo pedir el token de Google")));
        AiProvider ajeno = failingWith(new IllegalArgumentException("¿Cuánto cuesta el corte? Soy Ana, 612 345 678"));
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        Logger logger = (Logger) LoggerFactory.getLogger(AiProviderChain.class);
        appender.start();
        logger.addAppender(appender);
        try {
            new AiProviderChain(List.of(conCodigo, conCausa, ajeno), SETTINGS, clock, telemetry).generate(REQUEST);
        } finally {
            logger.detachAppender(appender);
        }

        List<String> lines = appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        assertThat(lines).contains(
                "Proveedor con-codigo falló (intento 1 de 2): claude-bedrock: error HTTP 403",
                "Proveedor con-causa falló (intento 1 de 1): claude-bedrock: error en la llamada (IllegalStateException)",
                "Proveedor ajeno falló (intento 1 de 1): IllegalArgumentException");
        assertThat(String.join("\n", lines)).doesNotContain("Ana").doesNotContain("612").doesNotContain("corte");
    }

    private static AiProvider failingWith(RuntimeException failure) {
        String name = failure instanceof AiProviderException e
                ? (e.getCause() == null ? "con-codigo" : "con-causa") : "ajeno";
        return new AiProvider() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public String model() {
                return "modelo-de-prueba";
            }

            @Override
            public AiResponse generate(AiRequest request) {
                throw failure;
            }
        };
    }

    @Test
    void sinRespuestaNoHayEslabon() {
        FakeAiProvider first = new FakeAiProvider("claude-vertex").failing();

        assertThat(chain(first).generate(REQUEST).answeringLink()).isNull();
    }

    // El plazo total (revisión del 29/10/2026, resiliencia): la cadena entera cabe en lo que tiene detrás.

    /**
     * Cada llamada espera hasta requestTimeout (8 s): con un plazo de 25 s caben tres intentos agotados (24 s) y el
     * cuarto ya no se empieza. Antes, con tres proveedores caídos la cadena tardaba 32 s y el cliente seguía esperando.
     */
    @Test
    void conPlazoNoEmpiezaUnIntentoQueNoCabriaEnEl() {
        AiProvider first = taking("claude-vertex", Duration.ofSeconds(8), true);
        AiProvider second = taking("gemini-vertex", Duration.ofSeconds(8), true);
        AiProvider third = taking("claude-bedrock", Duration.ofSeconds(8), false);

        ChainOutcome outcome = chain(first, second, third).generate(REQUEST, Duration.ofSeconds(25));

        assertThat(outcome.response()).isEmpty();
        assertThat(outcome.attempts()).extracting(ChainOutcome.Attempt::provider, ChainOutcome.Attempt::result)
                .containsExactly(tuple("claude-vertex", AttemptResult.TIMEOUT), tuple("claude-vertex", AttemptResult.TIMEOUT),
                        tuple("gemini-vertex", AttemptResult.TIMEOUT));
        assertThat(calls.get("claude-bedrock")).as("el cuarto intento no cabía: no se llama").isNull();
        assertThat(Duration.between(Instant.parse("2026-10-14T10:00:00Z"), clock.instant())).isEqualTo(Duration.ofSeconds(24));
    }

    /** Un plazo justo para un intento: se hace ese y ninguno más, aunque haya proveedores sin probar. */
    @Test
    void conPlazoParaUnSoloIntentoSoloSeHaceEse() {
        AiProvider first = taking("claude-vertex", Duration.ofSeconds(8), true);
        AiProvider second = taking("gemini-vertex", Duration.ofSeconds(1), false);

        ChainOutcome outcome = chain(first, second).generate(REQUEST, Duration.ofSeconds(8));

        assertThat(outcome.response()).isEmpty();
        assertThat(outcome.attempts()).hasSize(1);
        assertThat(calls.get("gemini-vertex")).isNull();
    }

    /**
     * La primera llamada se hace siempre, aunque el plazo sea más corto que el timeout de una llamada: con un reloj de
     * verdad siempre ha pasado algo entre empezar y mirar el plazo, y el chat de la web (plazo 9 s, timeout 8 s) se
     * quedaba sin IA en las pruebas de integración.
     */
    @Test
    void laPrimeraLlamadaSeHaceSiempre() {
        AiProvider first = taking("claude-vertex", Duration.ofSeconds(1), false);

        ChainOutcome outcome = chain(first).generate(REQUEST, Duration.ofSeconds(2));

        assertThat(outcome.response()).map(AiResponse::provider).contains("claude-vertex");
    }

    /** Con el primer circuito abierto no se ha llamado a nadie: la primera llamada de verdad es la del segundo. */
    @Test
    void conElPrimerCircuitoAbiertoLaPrimeraLlamadaEsLaDelSegundo() {
        AiProvider first = taking("claude-vertex", Duration.ofSeconds(8), true);
        AiProvider second = taking("gemini-vertex", Duration.ofSeconds(8), false);
        AiProviderChain chain = chain(first, second);
        chain.generate(REQUEST); // 2 fallos
        chain.generate(REQUEST); // 3.º: se abre
        assertThat(chain.stateOf("claude-vertex")).isEqualTo(CircuitBreaker.State.OPEN);

        ChainOutcome outcome = chain.generate(REQUEST, Duration.ofSeconds(8));

        assertThat(outcome.response()).map(AiResponse::provider).contains("gemini-vertex");
        assertThat(outcome.attempts()).extracting(ChainOutcome.Attempt::result)
                .containsExactly(AttemptResult.CIRCUITO_ABIERTO, AttemptResult.OK);
    }

    /** Las llamadas rápidas no gastan plazo: con proveedores que contestan en un segundo entran todos los intentos. */
    @Test
    void conPlazoHolgadoLaCadenaEsLaDeSiempre() {
        AiProvider first = taking("claude-vertex", Duration.ofSeconds(1), true);
        AiProvider second = taking("gemini-vertex", Duration.ofSeconds(1), true);
        AiProvider third = taking("claude-bedrock", Duration.ofSeconds(1), false);

        ChainOutcome outcome = chain(first, second, third).generate(REQUEST, Duration.ofSeconds(25));

        assertThat(outcome.response()).map(AiResponse::provider).contains("claude-bedrock");
        assertThat(outcome.attempts()).hasSize(4);
    }

    /** Sin plazo (generate sin Duration), como hasta ahora: todos los intentos que toquen. */
    @Test
    void sinPlazoSeHacenTodosLosIntentos() {
        AiProvider first = taking("claude-vertex", Duration.ofSeconds(8), true);
        AiProvider second = taking("gemini-vertex", Duration.ofSeconds(8), true);
        AiProvider third = taking("claude-bedrock", Duration.ofSeconds(8), false);

        ChainOutcome outcome = chain(first, second, third).generate(REQUEST);

        assertThat(outcome.response()).map(AiResponse::provider).contains("claude-bedrock");
        assertThat(outcome.attempts()).hasSize(4);
    }

    /** El plazo cuenta con lo que espera cada llamada según los ajustes, no con un valor fijo. */
    @Test
    void elPlazoCuentaConElTimeoutDeLosAjustes() {
        AiProvider first = taking("claude-vertex", Duration.ofSeconds(3), true);
        AiProvider second = taking("gemini-vertex", Duration.ofSeconds(3), false);
        ChainSettings tresSegundos = new ChainSettings(1, 3, Duration.ofMinutes(5), Duration.ofSeconds(3));

        ChainOutcome outcome = new AiProviderChain(List.of(first, second), tresSegundos, clock, telemetry)
                .generate(REQUEST, Duration.ofSeconds(9));

        assertThat(outcome.response()).map(AiResponse::provider).contains("gemini-vertex");
        assertThat(outcome.attempts()).hasSize(3);
    }

    /**
     * Con un límite de reloj (el chat de la web: 9 s desde que llega el mensaje, por los 10 s de Cloud Run), cada
     * llamada espera como mucho lo que queda hasta él, y nunca más que su plazo de siempre.
     */
    @Test
    void conLimiteCadaLlamadaEsperaComoMuchoLoQueQueda() {
        FakeAiProvider first = new FakeAiProvider("claude-vertex").taking(clock, Duration.ofSeconds(3)).thenFail();
        FakeAiProvider second = new FakeAiProvider("gemini-vertex");

        ChainOutcome outcome = chain(first, second).generateUntil(REQUEST, clock.instant().plusSeconds(9));

        assertThat(outcome.response()).map(AiResponse::provider).contains("claude-vertex");
        assertThat(first.timeouts()).containsExactly(Duration.ofSeconds(8), Duration.ofSeconds(6));
    }

    /** Un intento al que le quedan menos de dos segundos no se empieza: no acabaría, y el proveedor lo puede cobrar. */
    @Test
    void conLimiteNoEmpiezaUnIntentoAlQueLeQuedaMenosDelMinimo() {
        FakeAiProvider first = new FakeAiProvider("claude-vertex").taking(clock, Duration.ofSeconds(8))
                .failingWith(Kind.TIMEOUT);
        FakeAiProvider second = new FakeAiProvider("gemini-vertex");

        ChainOutcome outcome = chain(first, second).generateUntil(REQUEST, clock.instant().plusSeconds(9));

        assertThat(outcome.response()).isEmpty();
        assertThat(outcome.attempts()).hasSize(1);
        assertThat(first.calls()).isEqualTo(1);
        assertThat(second.calls()).isZero();
    }

    /** Con el límite ya encima no se llama a nadie: a diferencia del plazo de WhatsApp, aquí no hay primera llamada segura. */
    @Test
    void conElLimiteEncimaNoLlamaANadie() {
        FakeAiProvider first = new FakeAiProvider("claude-vertex");

        ChainOutcome outcome = chain(first).generateUntil(REQUEST, clock.instant().plusMillis(1_999));

        assertThat(outcome.response()).isEmpty();
        assertThat(outcome.attempts()).isEmpty();
        assertThat(first.calls()).isZero();
    }

    /** Con dos segundos justos, sí: la llamada se hace, con ese plazo. */
    @Test
    void conElMinimoJustoLlama() {
        FakeAiProvider first = new FakeAiProvider("claude-vertex");

        ChainOutcome outcome = chain(first).generateUntil(REQUEST, clock.instant().plusSeconds(2));

        assertThat(outcome.response()).map(AiResponse::provider).contains("claude-vertex");
        assertThat(first.timeouts()).containsExactly(Duration.ofSeconds(2));
    }

    /** Sin límite, como hasta ahora: al proveedor no se le da ningún plazo y usa el suyo. */
    @Test
    void sinLimiteNoSeLeDaPlazoAlProveedor() {
        FakeAiProvider first = new FakeAiProvider("claude-vertex");

        chain(first).generate(REQUEST);
        chain(first).generate(REQUEST, Duration.ofSeconds(25));

        assertThat(first.timeouts()).containsExactly(null, null);
    }

    private final Map<String, Integer> calls = new HashMap<>();

    /** Un proveedor que tarda lo que tarda (adelanta el reloj) y falla por tiempo agotado o contesta. */
    private AiProvider taking(String name, Duration perCall, boolean fails) {
        return new AiProvider() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public String model() {
                return "modelo-de-prueba";
            }

            @Override
            public AiResponse generate(AiRequest request) {
                calls.merge(name, 1, Integer::sum);
                clock.advance(perCall);
                if (fails) {
                    throw new AiProviderException(Kind.TIMEOUT, name + ": sin respuesta a tiempo");
                }
                return new AiResponse("respuesta de " + name, name, TokenUsage.of(100, 20));
            }
        };
    }

    private AiProviderChain chain(AiProvider... providers) {
        return new AiProviderChain(List.of(providers), SETTINGS, clock, telemetry);
    }
}
