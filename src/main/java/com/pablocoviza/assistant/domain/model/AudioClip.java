package com.pablocoviza.assistant.domain.model;

import java.time.Duration;
import java.util.Objects;

/**
 * El audio de un cliente, en memoria, mientras se transcribe (docs/voz/03-diseno.md, 3.5): los bytes, su formato y
 * la duración leída del propio fichero. No se guarda en ningún sitio ni se escribe en un log: quien lo tiene lo
 * suelta al acabar.
 */
public record AudioClip(byte[] bytes, String mimeType, Duration duration) {

    public AudioClip {
        Objects.requireNonNull(bytes, "bytes");
        Objects.requireNonNull(mimeType, "mimeType");
        Objects.requireNonNull(duration, "duration");
    }

    /** Los bytes no se imprimen. */
    @Override
    public String toString() {
        return "AudioClip[" + bytes.length + " bytes, " + duration.toMillis() + " ms]";
    }
}
