package com.pablocoviza.assistant.domain.audio;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;

/**
 * Lee cuánto dura un audio OGG con Opus (el formato de las notas de voz de WhatsApp) sin decodificarlo y sin
 * librerías (RFC 3533, 7845 y 6716). El webhook no trae la duración: se saca del fichero ya descargado, para no
 * transcribir lo que pasa del tope (docs/voz/03-diseno.md, 3.4).
 *
 * <p>Recorre las páginas y suma lo que dura cada paquete, que lo dice su primer byte. La posición final del fichero
 * (lo que usa un reproductor) solo se cree si cuadra con esa suma: la escribe quien manda el fichero. Lo que no sea
 * un OGG entero, de un solo flujo y con su cabecera OpusHead no se lee: vacío. No comprueba el CRC de las páginas.
 */
public final class OggOpusDuration {

    private static final byte[] CAPTURE = "OggS".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] OPUS_HEAD = "OpusHead".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] OPUS_TAGS = "OpusTags".getBytes(StandardCharsets.US_ASCII);
    private static final int PAGE_HEADER = 27;
    private static final int OPUS_HEAD_MIN = 19;
    private static final int SAMPLE_RATE = 48_000;
    /** Un paquete de Opus no pasa de 120 ms. */
    private static final int MAX_PACKET_SAMPLES = 5_760;
    /** Los primeros bytes de cada paquete, que es todo lo que se mira: la cabecera OpusHead entera cabe. */
    private static final int PEEK = OPUS_HEAD_MIN;

    private OggOpusDuration() {
    }

    /** La duración, o vacío si no es un OGG con Opus que se pueda leer entero. */
    public static Optional<Duration> of(byte[] file) {
        if (file == null) {
            return Optional.empty();
        }
        byte[] peek = new byte[PEEK];
        int packetLength = 0;
        int packetIndex = 0;
        int serial = 0;
        int preSkip = 0;
        long samples = 0;
        long lastGranule = 0;
        int offset = 0;
        boolean firstPage = true;
        while (offset < file.length) {
            if (file.length - offset < PAGE_HEADER || !startsWith(file, offset, file.length, CAPTURE) || file[offset + 4] != 0) {
                return Optional.empty();
            }
            int pageSerial = int32(file, offset + 14);
            if (!firstPage && pageSerial != serial) {
                return Optional.empty();
            }
            serial = pageSerial;
            firstPage = false;
            long granule = int64(file, offset + 6);
            int segments = file[offset + 26] & 0xFF;
            int data = offset + PAGE_HEADER + segments;
            if (data > file.length) {
                return Optional.empty();
            }
            for (int i = 0; i < segments; i++) {
                int lacing = file[offset + PAGE_HEADER + i] & 0xFF;
                if (data + lacing > file.length) {
                    return Optional.empty();
                }
                int copied = Math.min(lacing, PEEK - Math.min(packetLength, PEEK));
                System.arraycopy(file, data, peek, Math.min(packetLength, PEEK), copied);
                packetLength += lacing;
                data += lacing;
                if (lacing == 255) {
                    continue;
                }
                // Un segmento de menos de 255 bytes cierra el paquete.
                if (packetIndex == 0) {
                    if (packetLength < OPUS_HEAD_MIN || !startsWith(peek, 0, PEEK, OPUS_HEAD) || (peek[8] & 0xF0) != 0) {
                        return Optional.empty();
                    }
                    preSkip = (peek[10] & 0xFF) | (peek[11] & 0xFF) << 8;
                } else if (packetIndex == 1) {
                    if (!startsWith(peek, 0, Math.min(packetLength, PEEK), OPUS_TAGS)) {
                        return Optional.empty();
                    }
                } else {
                    int packetSamples = packetSamples(peek, packetLength);
                    if (packetSamples < 0) {
                        return Optional.empty();
                    }
                    samples += packetSamples;
                }
                packetIndex++;
                packetLength = 0;
            }
            if (granule >= 0) {
                lastGranule = granule;
            }
            offset = data;
        }
        // Sin la cabecera, o con un paquete a medias al acabarse el fichero: no es un audio entero.
        if (packetIndex == 0 || packetLength != 0) {
            return Optional.empty();
        }
        boolean granuleFits = lastGranule <= samples && lastGranule >= samples - MAX_PACKET_SAMPLES;
        long played = Math.max(0, (granuleFits ? lastGranule : samples) - preSkip);
        return Optional.of(Duration.ofNanos(played * 1_000_000_000L / SAMPLE_RATE));
    }

    /**
     * Las muestras a 48 kHz de un paquete de Opus, por su primer byte (TOC, RFC 6716, 3.1): los 5 bits altos dicen
     * cuánto dura cada trama y los 2 bajos, cuántas lleva. -1 si el paquete no vale.
     */
    private static int packetSamples(byte[] peek, int length) {
        if (length < 1) {
            return -1;
        }
        int toc = peek[0] & 0xFF;
        int config = toc >> 3;
        int frameSamples;
        if (config < 12) {
            // SILK: 10, 20, 40 o 60 ms.
            frameSamples = new int[] {480, 960, 1920, 2880}[config % 4];
        } else if (config < 16) {
            // Híbrido: 10 o 20 ms.
            frameSamples = config % 2 == 0 ? 480 : 960;
        } else {
            // CELT: 2,5, 5, 10 o 20 ms.
            frameSamples = 120 << (config % 4);
        }
        int frames;
        switch (toc & 0x03) {
            case 0 -> frames = 1;
            case 1, 2 -> frames = 2;
            default -> {
                if (length < 2) {
                    return -1;
                }
                frames = peek[1] & 0x3F;
            }
        }
        int total = frames * frameSamples;
        return frames == 0 || total > MAX_PACKET_SAMPLES ? -1 : total;
    }

    private static boolean startsWith(byte[] bytes, int offset, int end, byte[] prefix) {
        return end - offset >= prefix.length
                && Arrays.equals(bytes, offset, offset + prefix.length, prefix, 0, prefix.length);
    }

    private static int int32(byte[] bytes, int offset) {
        return (bytes[offset] & 0xFF) | (bytes[offset + 1] & 0xFF) << 8 | (bytes[offset + 2] & 0xFF) << 16
                | (bytes[offset + 3] & 0xFF) << 24;
    }

    private static long int64(byte[] bytes, int offset) {
        return (int32(bytes, offset) & 0xFFFFFFFFL) | (long) int32(bytes, offset + 4) << 32;
    }
}
