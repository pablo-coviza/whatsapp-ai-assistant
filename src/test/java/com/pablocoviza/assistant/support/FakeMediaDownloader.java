package com.pablocoviza.assistant.support;

import com.pablocoviza.assistant.application.port.out.MediaDownloader;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.MediaRef;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

/**
 * Descarga de pruebas: devuelve lo que se le diga y guarda las llamadas. Sin decirle nada, una nota de voz de 5 s
 * construida al momento (OggOpusBuilder): ningún audio de verdad.
 */
public class FakeMediaDownloader implements MediaDownloader {

    /** Una llamada: de qué negocio, qué medio y hasta cuándo había plazo. */
    public record Call(Business business, MediaRef media, Instant deadline) {
    }

    private final List<Call> calls = new CopyOnWriteArrayList<>();
    private volatile Supplier<Result> answer = () -> new Result.Downloaded(OggOpusBuilder.voiceNote(Duration.ofSeconds(5)));
    private volatile byte[] lastBytes;

    /** Desde ahora baja una nota de voz de esa duración. */
    public FakeMediaDownloader note(Duration duration) {
        return bytes(OggOpusBuilder.voiceNote(duration));
    }

    /** Desde ahora baja estos bytes (una copia cada vez). */
    public FakeMediaDownloader bytes(byte[] bytes) {
        answer = () -> new Result.Downloaded(bytes.clone());
        return this;
    }

    public FakeMediaDownloader answering(Result result) {
        answer = () -> result;
        return this;
    }

    public FakeMediaDownloader failing(Failure failure) {
        return answering(new Result.Failed(failure));
    }

    @Override
    public Result download(Business business, MediaRef media, Instant deadline) {
        calls.add(new Call(business, media, deadline));
        Result result = answer.get();
        if (result instanceof Result.Downloaded downloaded) {
            lastBytes = downloaded.bytes();
        }
        return result;
    }

    public List<Call> calls() {
        return List.copyOf(calls);
    }

    /** El mismo array que se entregó la última vez: para comprobar que quien lo recibió lo borra al acabar. */
    public byte[] lastBytes() {
        return lastBytes;
    }
}
