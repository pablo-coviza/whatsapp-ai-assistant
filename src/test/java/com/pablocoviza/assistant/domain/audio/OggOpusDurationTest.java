package com.pablocoviza.assistant.domain.audio;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.support.OggOpusBuilder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * La duración de una nota de voz se lee del propio fichero (docs/voz/03-diseno.md, 3.4): el webhook no la trae. Los
 * OGG se construyen aquí, página a página.
 */
class OggOpusDurationTest {

    @ParameterizedTest
    @ValueSource(ints = {3, 57, 59})
    void leeLaDuracionDeUnaNotaDeVoz(int seconds) {
        byte[] note = OggOpusBuilder.voiceNote(Duration.ofSeconds(seconds));

        assertThat(OggOpusDuration.of(note)).contains(Duration.ofSeconds(seconds));
    }

    @Test
    void leeUnaDuracionQueNoSonSegundosEnteros() {
        assertThat(OggOpusDuration.of(OggOpusBuilder.voiceNote(Duration.ofMillis(1730)))).contains(Duration.ofMillis(1730));
    }

    /** Un fichero cortado daría media frase: no se da por bueno, esté cortado donde esté. */
    @Test
    void unFicheroTruncadoNoSeLee() {
        byte[] note = OggOpusBuilder.voiceNote(Duration.ofSeconds(3));

        for (int cut : new int[] {1, 20, 27, 40, 60, note.length / 2, note.length - 200, note.length - 1}) {
            assertThat(OggOpusDuration.of(Arrays.copyOf(note, cut))).as("cortado en " + cut).isEmpty();
        }
    }

    /** Un OGG con otro códec (Vorbis) o que empieza por OpusTags no es una nota de voz que se pueda transcribir. */
    @Test
    void sinLaCabeceraOpusHeadNoSeLee() {
        byte[] vorbis = new OggOpusBuilder()
                .page(0x02, 0, List.of("\u0001vorbis-y-su-cabecera-de-identificacion".getBytes(StandardCharsets.ISO_8859_1)))
                .page(0x04, 48000, OggOpusBuilder.packets(50, OggOpusBuilder.TOC_20_MS)).bytes();
        byte[] tagsFirst = new OggOpusBuilder()
                .page(0x02, 0, List.of(OggOpusBuilder.opusTags()))
                .page(0x04, 48000, OggOpusBuilder.packets(50, OggOpusBuilder.TOC_20_MS)).bytes();
        byte[] shortHead = new OggOpusBuilder().page(0x02, 0, List.of("OpusHead".getBytes(StandardCharsets.US_ASCII))).bytes();

        assertThat(OggOpusDuration.of(vorbis)).isEmpty();
        assertThat(OggOpusDuration.of(tagsFirst)).isEmpty();
        assertThat(OggOpusDuration.of(shortHead)).isEmpty();
    }

    /**
     * La posición final la escribe quien manda el fichero. Si no cuadra con los paquetes que trae, manda lo que hay
     * de verdad: un audio de 59 s que dice durar 3 no se cuela por el tope, y uno de 3 s que dice durar dos horas
     * tampoco se rechaza por largo.
     */
    @Test
    void siLaPosicionFinalMienteCuentanLosPaquetes() {
        byte[] saysShort = OggOpusBuilder.voiceNote(Duration.ofSeconds(59), Duration.ofSeconds(3));
        byte[] saysLong = OggOpusBuilder.voiceNote(Duration.ofSeconds(3), Duration.ofHours(2));

        assertThat(OggOpusDuration.of(saysShort)).hasValueSatisfying(duration ->
                assertThat(duration).isBetween(Duration.ofSeconds(59), Duration.ofMillis(59_020)));
        assertThat(OggOpusDuration.of(saysLong)).hasValueSatisfying(duration ->
                assertThat(duration).isBetween(Duration.ofSeconds(3), Duration.ofMillis(3_020)));
    }

    @Test
    void loQueNoEsUnOggNoSeLee() {
        assertThat(OggOpusDuration.of(null)).isEmpty();
        assertThat(OggOpusDuration.of(new byte[0])).isEmpty();
        assertThat(OggOpusDuration.of("ID3\u0004\u0000 un mp3 con su etiqueta".getBytes(StandardCharsets.ISO_8859_1))).isEmpty();
        assertThat(OggOpusDuration.of(new byte[4096])).isEmpty();
        byte[] trailingGarbage = OggOpusBuilder.voiceNote(Duration.ofSeconds(3));
        trailingGarbage = Arrays.copyOf(trailingGarbage, trailingGarbage.length + 64);
        assertThat(OggOpusDuration.of(trailingGarbage)).as("basura detrás de la última página").isEmpty();
    }

    /** Cada paquete dice en su primer byte (TOC) cuánto dura y cuántas tramas lleva (RFC 6716, 3.1). */
    @Test
    void sumaLaDuracionDeCadaPaqueteSegunSuCabecera() {
        // 60 ms de SILK (config 3) con dos tramas: 120 ms. 2,5 ms de CELT (config 16), una trama. 20 ms híbrido
        // (config 13) con 3 tramas en el segundo byte: 60 ms. Total 182,5 ms; la posición final no cuadra (0).
        byte[] threeFrames = OggOpusBuilder.packet(13 << 3 | 3, 40);
        threeFrames[1] = 3;
        byte[] file = new OggOpusBuilder().page(0x02, 0, List.of(headWithoutPreSkip())).page(0, 0, List.of(OggOpusBuilder.opusTags()))
                .page(0x04, 0, List.of(OggOpusBuilder.packet(3 << 3 | 1, 40), OggOpusBuilder.packet(16 << 3, 40), threeFrames))
                .bytes();

        assertThat(OggOpusDuration.of(file)).contains(Duration.ofNanos(182_500_000));
    }

    /** Un paquete de más de 255 bytes ocupa varios segmentos y puede seguir en la página siguiente: cuenta una vez. */
    @Test
    void unPaqueteQueSigueEnLaPaginaSiguienteCuentaUnaVez() {
        byte[] big = OggOpusBuilder.packet(OggOpusBuilder.TOC_20_MS, 600);
        byte[] file = new OggOpusBuilder().page(0x02, 0, List.of(headWithoutPreSkip())).page(0, 0, List.of(OggOpusBuilder.opusTags()))
                // 510 bytes en dos segmentos de 255 sin cerrar; los 90 que faltan, en la página siguiente.
                .rawPage(OggOpusBuilder.serial(), 0, -1, new byte[] {(byte) 255, (byte) 255}, Arrays.copyOf(big, 510))
                .rawPage(OggOpusBuilder.serial(), 0x05, 960, new byte[] {90}, Arrays.copyOfRange(big, 510, 600))
                .bytes();

        assertThat(OggOpusDuration.of(file)).contains(Duration.ofMillis(20));
    }

    /** Dos flujos mezclados o encadenados no son una nota de voz: no se intenta adivinar cuál vale. */
    @Test
    void unFicheroConDosFlujosNoSeLee() {
        byte[] file = new OggOpusBuilder().headers()
                .page(0, 48000, OggOpusBuilder.packets(50, OggOpusBuilder.TOC_20_MS))
                .rawPage(0x1234, 0x04, 96000, new byte[] {40}, OggOpusBuilder.packet(OggOpusBuilder.TOC_20_MS, 40))
                .bytes();

        assertThat(OggOpusDuration.of(file)).isEmpty();
    }

    /** Las cabeceras sin ningún paquete de audio son un audio de cero segundos. */
    @Test
    void sinPaquetesDeAudioDuraCero() {
        assertThat(OggOpusDuration.of(new OggOpusBuilder().headers().bytes())).contains(Duration.ZERO);
    }

    /** Un paquete vacío, o uno que dice llevar varias tramas y no trae el byte que dice cuántas, no vale. */
    @Test
    void unPaqueteMalFormadoNoSeLee() {
        byte[] noFrameCount = new OggOpusBuilder().headers()
                .page(0x04, 960, List.of(new byte[] {(byte) (OggOpusBuilder.TOC_20_MS | 3)})).bytes();
        byte[] zeroFrames = new OggOpusBuilder().headers()
                .page(0x04, 960, List.of(new byte[] {(byte) (OggOpusBuilder.TOC_20_MS | 3), 0})).bytes();
        byte[] tooLong = new OggOpusBuilder().headers()
                .page(0x04, 960, List.of(new byte[] {(byte) (OggOpusBuilder.TOC_20_MS | 3), 7})).bytes();

        byte[] empty = new OggOpusBuilder().headers().page(0x04, 960, List.of(new byte[0])).bytes();

        assertThat(OggOpusDuration.of(empty)).isEmpty();
        assertThat(OggOpusDuration.of(noFrameCount)).isEmpty();
        assertThat(OggOpusDuration.of(zeroFrames)).isEmpty();
        assertThat(OggOpusDuration.of(tooLong)).as("un paquete no pasa de 120 ms").isEmpty();
    }

    private static byte[] headWithoutPreSkip() {
        byte[] head = OggOpusBuilder.opusHead();
        head[10] = 0;
        head[11] = 0;
        return head;
    }
}
