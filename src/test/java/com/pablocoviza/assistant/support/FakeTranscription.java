package com.pablocoviza.assistant.support;

import com.pablocoviza.assistant.application.port.out.TranscriptionPort;
import com.pablocoviza.assistant.domain.model.AudioClip;
import com.pablocoviza.assistant.domain.model.Transcript;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * Transcripción de pruebas: devuelve lo que se le programe, por orden, y después su respuesta fija. Sin programar
 * nada, entiende «texto de la nota» en castellano y factura la duración del audio hacia arriba. Guarda los audios
 * que le llegan (sin sus bytes: la duración y el formato) para comprobar cuántas veces se la llama.
 */
public class FakeTranscription implements TranscriptionPort {

    /** Lo que llegó en una llamada: nunca los bytes. */
    public record Call(int bytes, String mimeType, long durationMs) {
    }

    private final Deque<Function<AudioClip, Result>> plan = new ArrayDeque<>();
    private final List<Call> calls = new CopyOnWriteArrayList<>();
    private volatile Function<AudioClip, Result> fixed = audio -> transcribed("texto de la nota", "es-es", audio);
    private volatile Runnable beforeAnswer = () -> { };

    /** Desde ahora entiende siempre este texto. */
    public FakeTranscription hearing(String text) {
        fixed = audio -> transcribed(text, "es-es", audio);
        return this;
    }

    public FakeTranscription hearing(String text, String language) {
        fixed = audio -> transcribed(text, language, audio);
        return this;
    }

    /** La siguiente llamada, y las que se encadenen, entienden esto; después vuelve a la respuesta fija. */
    public synchronized FakeTranscription thenHear(String text) {
        plan.add(audio -> transcribed(text, "es-es", audio));
        return this;
    }

    public synchronized FakeTranscription thenAnswer(Result result) {
        plan.add(audio -> result);
        return this;
    }

    /** Desde ahora falla siempre así. */
    public FakeTranscription failing(Failure failure, int unansweredAttempts) {
        fixed = audio -> new Result.Failed(failure, unansweredAttempts);
        return this;
    }

    /** Algo que pasa mientras «se transcribe» (el negocio contesta, llega otro audio): se ejecuta en cada llamada. */
    public FakeTranscription whileTranscribing(Runnable action) {
        beforeAnswer = action;
        return this;
    }

    @Override
    public Result transcribe(AudioClip audio, Instant deadline) {
        calls.add(new Call(audio.bytes().length, audio.mimeType(), audio.duration().toMillis()));
        beforeAnswer.run();
        Function<AudioClip, Result> step;
        synchronized (this) {
            step = plan.isEmpty() ? fixed : plan.poll();
        }
        return step.apply(audio);
    }

    public List<Call> calls() {
        return List.copyOf(calls);
    }

    private static Result transcribed(String text, String language, AudioClip audio) {
        return new Result.Transcribed(new Transcript(text, language, (int) Math.ceil(audio.duration().toMillis() / 1000.0)), 0);
    }
}
