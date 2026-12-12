package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.VoiceSwitchRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.driven.memory.InMemoryVoiceSwitchRepository;
import com.pablocoviza.assistant.support.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * El interruptor de la voz por negocio (docs/voz/03-diseno.md, 3.14): sin documento, apagado, o encendido si la voz va
 * para todos; se enciende y se apaga sin desplegar, con una caché de un minuto; y si el almacén falla vale la última
 * lectura buena o, sin ella, apagado.
 */
class VoiceSwitchTest {

    private static final BusinessId NORA = new BusinessId("estudio-nora");
    private static final BusinessId LOLA = new BusinessId("demo-peluqueria-lola");

    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-12T10:00:00Z"), ZoneId.of("Europe/Madrid"));
    private final InMemoryVoiceSwitchRepository stored = new InMemoryVoiceSwitchRepository();
    private final AtomicInteger reads = new AtomicInteger();
    private boolean storeDown;
    private final VoiceSwitchRepository repository = business -> {
        reads.incrementAndGet();
        if (storeDown) {
            throw new IllegalStateException("almacén caído");
        }
        return stored.voiceEnabled(business);
    };
    private final VoiceSwitch voiceSwitch = new VoiceSwitch(repository, clock);

    @Test
    void sinDocumentoEstaApagado() {
        assertThat(voiceSwitch.on(NORA)).isFalse();
    }

    @Test
    void valeIgualParaUnNegocioYParaUnaDemoCadaUnoConElSuyo() {
        stored.set(NORA, true);
        stored.set(LOLA, false);

        assertThat(voiceSwitch.on(NORA)).isTrue();
        assertThat(voiceSwitch.on(LOLA)).isFalse();
    }

    @Test
    void seEnciendeYSeApagaSinReiniciarConUnaCacheDeUnMinuto() {
        assertThat(voiceSwitch.on(NORA)).isFalse();
        stored.set(NORA, true);
        clock.advance(Duration.ofSeconds(59));
        assertThat(voiceSwitch.on(NORA)).as("dentro del minuto vale lo leído").isFalse();
        assertThat(reads).hasValue(1);

        clock.advance(Duration.ofSeconds(2));
        assertThat(voiceSwitch.on(NORA)).as("pasado el minuto, encendido").isTrue();

        stored.set(NORA, false);
        clock.advance(Duration.ofSeconds(61));
        assertThat(voiceSwitch.on(NORA)).as("y apagado otra vez").isFalse();
        assertThat(reads).hasValue(3);
    }

    @Test
    void siElAlmacenFallaValeLaUltimaLecturaBuena() {
        stored.set(NORA, true);
        assertThat(voiceSwitch.on(NORA)).isTrue();
        storeDown = true;
        clock.advance(Duration.ofMinutes(5));

        assertThat(voiceSwitch.on(NORA)).isTrue();
        assertThat(voiceSwitch.on(NORA)).isTrue();
        assertThat(reads).as("un fallo tampoco se reintenta en cada mensaje").hasValue(2);
    }

    @Test
    void siElAlmacenFallaYNoHayLecturaBuenaEstaApagado() {
        storeDown = true;

        assertThat(voiceSwitch.on(NORA)).isFalse();

        storeDown = false;
        stored.set(NORA, true);
        clock.advance(Duration.ofSeconds(61));
        assertThat(voiceSwitch.on(NORA)).as("cuando vuelve, se lee").isTrue();
    }

    @Test
    void unValorQueNoEsUnSiONoEsApagado() {
        VoiceSwitch odd = new VoiceSwitch(business -> Optional.empty(), clock);

        assertThat(odd.on(NORA)).isFalse();
    }

    /** La voz para todos (assistant.voice.default-on, decidida por Pablo el 13/11/2026): manda quien no tiene documento. */
    @Nested
    class ParaTodos {

        private final VoiceSwitch forAll = new VoiceSwitch(repository, clock, true);

        @Test
        void sinDocumentoEstaEncendidaTambienEnUnaDemoRecienSubida() {
            assertThat(forAll.on(NORA)).isTrue();
            assertThat(forAll.on(LOLA)).isTrue();
        }

        @Test
        void unNegocioSeApagaConSuDocumentoYLosDemasSiguenEncendidos() {
            stored.set(NORA, false);

            assertThat(forAll.on(NORA)).isFalse();
            assertThat(forAll.on(LOLA)).isTrue();
        }

        @Test
        void alBorrarElDocumentoVuelveALoDeTodos() {
            stored.set(NORA, false);
            assertThat(forAll.on(NORA)).isFalse();

            stored.remove(NORA);
            clock.advance(Duration.ofSeconds(61));

            assertThat(forAll.on(NORA)).isTrue();
        }

        /** Sin lectura buena no se sabe si ese negocio la tenía apagada: lo prudente es no transcribir. */
        @Test
        void siElAlmacenFallaYNoHayLecturaBuenaEstaApagada() {
            storeDown = true;

            assertThat(forAll.on(NORA)).isFalse();

            storeDown = false;
            clock.advance(Duration.ofSeconds(61));
            assertThat(forAll.on(NORA)).as("cuando vuelve, vale lo de todos").isTrue();
        }

        @Test
        void siElAlmacenFallaValeLaUltimaLecturaBuena() {
            assertThat(forAll.on(NORA)).isTrue();
            stored.set(LOLA, false);
            assertThat(forAll.on(LOLA)).isFalse();
            storeDown = true;
            clock.advance(Duration.ofMinutes(5));

            assertThat(forAll.on(NORA)).isTrue();
            assertThat(forAll.on(LOLA)).as("la que estaba apagada sigue apagada").isFalse();
        }
    }
}
