package com.pablocoviza.assistant.support;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Construye ficheros OGG con Opus para los tests, página a página, con la forma del RFC 7845: sin ffmpeg y sin ningún
 * audio en git. Los paquetes llevan una cabecera (TOC) válida y un relleno que no se puede decodificar: aquí nadie
 * los decodifica. El CRC de las páginas va a cero (el asistente no lo comprueba).
 */
public final class OggOpusBuilder {

    /** Lo que descarta el decodificador al arrancar; el valor típico de un codificador de Opus. */
    public static final int PRE_SKIP = 312;
    /** TOC de un paquete de voz de 20 ms, mono, con una sola trama (SILK de banda ancha): 960 muestras a 48 kHz. */
    public static final int TOC_20_MS = 9 << 3;
    private static final int SAMPLES_20_MS = 960;
    private static final int SERIAL = 0x0BADCAFE;

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private int sequence;

    /**
     * Una nota de voz como las de WhatsApp: paquetes de 20 ms, una página por segundo, y la posición final recortada
     * para que dure justo eso.
     */
    public static byte[] voiceNote(Duration duration) {
        return voiceNote(duration, duration);
    }

    /** Lo mismo, pero la última página dice que el audio dura claimed: para probar un fichero que miente. */
    public static byte[] voiceNote(Duration real, Duration claimed) {
        OggOpusBuilder ogg = new OggOpusBuilder().headers();
        long wanted = real.toMillis() * 48 + PRE_SKIP;
        long packets = (wanted + SAMPLES_20_MS - 1) / SAMPLES_20_MS;
        long written = 0;
        while (written < packets) {
            int inPage = (int) Math.min(50, packets - written);
            written += inPage;
            boolean last = written == packets;
            long granule = last ? claimed.toMillis() * 48 + PRE_SKIP : written * SAMPLES_20_MS;
            ogg.page(last ? 0x04 : 0, granule, packets(inPage, TOC_20_MS));
        }
        return ogg.bytes();
    }

    /** Las dos páginas de cabecera: OpusHead (mono, con PRE_SKIP) y OpusTags. */
    public OggOpusBuilder headers() {
        return page(0x02, 0, List.of(opusHead())).page(0, 0, List.of(opusTags()));
    }

    /** Una página con esos paquetes enteros. headerType: 0x01 continúa un paquete, 0x02 primera, 0x04 última. */
    public OggOpusBuilder page(int headerType, long granule, List<byte[]> packets) {
        ByteArrayOutputStream lacing = new ByteArrayOutputStream();
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        for (byte[] packet : packets) {
            int left = packet.length;
            while (left >= 255) {
                lacing.write(255);
                left -= 255;
            }
            lacing.write(left);
            data.writeBytes(packet);
        }
        return rawPage(SERIAL, headerType, granule, lacing.toByteArray(), data.toByteArray());
    }

    /** Una página con la tabla de segmentos tal cual: para paquetes que siguen en la página siguiente. */
    public OggOpusBuilder rawPage(int serial, int headerType, long granule, byte[] lacing, byte[] data) {
        ByteBuffer header = ByteBuffer.allocate(27).order(ByteOrder.LITTLE_ENDIAN);
        header.put("OggS".getBytes(StandardCharsets.US_ASCII)).put((byte) 0).put((byte) headerType).putLong(granule)
                .putInt(serial).putInt(sequence++).putInt(0).put((byte) lacing.length);
        out.writeBytes(header.array());
        out.writeBytes(lacing);
        out.writeBytes(data);
        return this;
    }

    public byte[] bytes() {
        return out.toByteArray();
    }

    public static int serial() {
        return SERIAL;
    }

    /** n paquetes con ese TOC y 40 bytes de relleno. */
    public static List<byte[]> packets(int n, int toc) {
        List<byte[]> packets = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            packets.add(packet(toc, 40));
        }
        return packets;
    }

    /** Un paquete de size bytes que empieza por ese TOC. */
    public static byte[] packet(int toc, int size) {
        byte[] packet = new byte[size];
        packet[0] = (byte) toc;
        for (int i = 1; i < size; i++) {
            packet[i] = (byte) (i * 31);
        }
        return packet;
    }

    public static byte[] opusHead() {
        ByteBuffer head = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN);
        head.put("OpusHead".getBytes(StandardCharsets.US_ASCII)).put((byte) 1).put((byte) 1).putShort((short) PRE_SKIP)
                .putInt(16000).putShort((short) 0).put((byte) 0);
        return head.array();
    }

    public static byte[] opusTags() {
        ByteBuffer tags = ByteBuffer.allocate(8 + 4 + 5 + 4).order(ByteOrder.LITTLE_ENDIAN);
        tags.put("OpusTags".getBytes(StandardCharsets.US_ASCII)).putInt(5).put("tests".getBytes(StandardCharsets.US_ASCII))
                .putInt(0);
        return tags.array();
    }
}
