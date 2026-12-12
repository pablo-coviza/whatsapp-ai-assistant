package com.pablocoviza.assistant.support;

import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.port.out.AiProviderException;
import com.pablocoviza.assistant.domain.model.AiRequest;
import com.pablocoviza.assistant.domain.model.AiResponse;
import com.pablocoviza.assistant.domain.model.TokenUsage;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** Proveedor de pruebas: falla o contesta según lo que se le programe. */
public class FakeAiProvider implements AiProvider {

    private final String name;
    /** Un paso del plan: contesta (kind nulo) o falla con esa clase de fallo. */
    private record Step(AiProviderException.Kind failure) {
    }

    private final Deque<Step> plan = new ArrayDeque<>();
    private Step defaultStep = new Step(null);
    private int calls;
    private AiRequest lastRequest;
    private String text;
    private final Deque<String> texts = new ArrayDeque<>();
    private MutableClock clock;
    private Duration perCall;
    private final List<Duration> timeouts = new ArrayList<>();

    public FakeAiProvider(String name) {
        this.name = name;
    }

    /** Contesta con este texto en lugar de «respuesta de <nombre>». */
    public FakeAiProvider replyingWith(String text) {
        this.text = text;
        return this;
    }

    /** La siguiente respuesta, y las que se encadenen, en orden; después vuelve al texto fijo. */
    public FakeAiProvider thenReply(String text) {
        texts.add(text);
        return this;
    }

    /** Cada llamada tarda esto: adelanta el reloj de la prueba antes de contestar o de fallar. */
    public FakeAiProvider taking(MutableClock clock, Duration perCall) {
        this.clock = clock;
        this.perCall = perCall;
        return this;
    }

    /** El plazo que se le dio en cada llamada, en orden; null en las que no llevaban ninguno. */
    public List<Duration> timeouts() {
        return timeouts;
    }

    public FakeAiProvider failing() {
        return failingWith(AiProviderException.Kind.ERROR);
    }

    /** Falla siempre con esta clase de fallo (RECHAZO, VACIA, TIMEOUT...). */
    public FakeAiProvider failingWith(AiProviderException.Kind kind) {
        defaultStep = new Step(kind);
        return this;
    }

    public FakeAiProvider thenFail() {
        return thenFailWith(AiProviderException.Kind.ERROR);
    }

    /** La siguiente llamada falla con esta clase de fallo. */
    public FakeAiProvider thenFailWith(AiProviderException.Kind kind) {
        plan.add(new Step(kind));
        return this;
    }

    public FakeAiProvider thenSucceed() {
        plan.add(new Step(null));
        return this;
    }

    public int calls() {
        return calls;
    }

    public AiRequest lastRequest() {
        return lastRequest;
    }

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
        return answer(request, null);
    }

    @Override
    public AiResponse generate(AiRequest request, Duration timeout) {
        return answer(request, timeout);
    }

    private AiResponse answer(AiRequest request, Duration timeout) {
        calls++;
        lastRequest = request;
        timeouts.add(timeout);
        if (clock != null) {
            clock.advance(perCall);
        }
        Step step = plan.isEmpty() ? defaultStep : plan.poll();
        if (step.failure() != null) {
            throw new AiProviderException(step.failure(), name + " caído");
        }
        String reply = !texts.isEmpty() ? texts.poll() : text != null ? text : "respuesta de " + name;
        return new AiResponse(reply, name, TokenUsage.of(5_000, 300));
    }
}
