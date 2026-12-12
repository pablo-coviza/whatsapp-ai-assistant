package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.model.AudioClip;
import com.pablocoviza.assistant.domain.model.Transcript;
import java.time.Instant;

/**
 * Pasa a texto el audio de un cliente (docs/voz/03-diseno.md, 3.16). No sabe nada del proveedor: hay un adaptador
 * por cada uno. Nunca lanza: lo que falle vuelve como resultado, para que el cliente reciba siempre una respuesta.
 */
public interface TranscriptionPort {

    /** deadline: la hora a la que se acaba el plazo de toda la etapa; la transcripción no la pasa. */
    Result transcribe(AudioClip audio, Instant deadline);

    /**
     * unansweredAttempts: las llamadas que salieron hacia el proveedor y se quedaron sin respuesta. Puede que se
     * hayan cobrado, así que quien llama las cuenta, acabe como acabe la transcripción (3.13).
     */
    sealed interface Result {

        int unansweredAttempts();

        record Transcribed(Transcript transcript, int unansweredAttempts) implements Result {
        }

        record Failed(Failure failure, int unansweredAttempts) implements Result {
        }
    }

    /**
     * ERROR: el proveedor contestó con un error claro (no se cobra) o no se pudo ni llamar. SIN_RESPUESTA: la última
     * llamada salió y no contestó a tiempo. SIN_PLAZO: no quedaba plazo para llamar.
     */
    enum Failure { ERROR, SIN_RESPUESTA, SIN_PLAZO }
}
