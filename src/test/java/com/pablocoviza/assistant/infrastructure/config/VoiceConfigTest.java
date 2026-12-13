package com.pablocoviza.assistant.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.AssistantApplication;
import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.port.out.MediaDownloader;
import com.pablocoviza.assistant.application.port.out.TranscriptionPort;
import com.pablocoviza.assistant.application.settings.VoiceSettings;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.application.service.VoiceSwitch;
import com.pablocoviza.assistant.domain.model.AudioClip;
import com.pablocoviza.assistant.driven.speech.ChirpTranscriptionAdapter;
import com.pablocoviza.assistant.support.FakeAiProvider;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.StandardEnvironment;

/**
 * La configuración de las notas de voz (assistant.voice): apagadas por defecto, y encendidas solo arrancan con lo
 * que hace falta para transcribir dentro de la UE.
 */
class VoiceConfigTest {

    private static final AudioClip CLIP = new AudioClip(new byte[] {1, 2, 3}, "audio/ogg; codecs=opus", Duration.ofSeconds(2));

    private static ConfigurableApplicationContext run(String... properties) {
        return new SpringApplicationBuilder(AssistantApplication.class, Providers.class)
                .web(WebApplicationType.NONE)
                .profiles("test")
                .run(Arrays.stream(properties).map(property -> "--" + property).toArray(String[]::new));
    }

    /** Por defecto: Chirp 3 en la multirregión eu, castellano primero, y apagado. */
    @Test
    void porDefectoEstaApagadaYApuntaALaMultirregionDeLaUe() throws IOException {
        StandardEnvironment env = EuEndpointsTest.defaults();

        assertThat(env.getProperty("assistant.voice.enabled")).isEqualTo("false");
        assertThat(env.getProperty("assistant.voice.transcription.base-url")).isEqualTo("https://eu-speech.googleapis.com");
        assertThat(env.getProperty("assistant.voice.transcription.languages[0]")).isEqualTo("es-ES");
        assertThat(env.getProperty("assistant.voice.transcription.languages[1]")).as("la pareja principal: castellano e inglés (Pablo, 12/12/2026)").isEqualTo("en-US");
        assertThat(env.getProperty("assistant.voice.transcription.languages[2]"))
                .as("con tres idiomas no se transcribió ninguna nota en producción (12/12/2026)").isNull();
        assertThat(env.getProperty("assistant.voice.download.hosts[0]")).isEqualTo("lookaside.fbsbx.com");
        assertThat(env.getProperty("assistant.voice.download.max-bytes")).isEqualTo("1048576");
    }

    /** Apagada y sin proyecto de Google (en local o en un test), la app arranca y la transcripción no llama a nadie. */
    @Test
    void apagadaArrancaSinProyectoYSinCredenciales() {
        try (ConfigurableApplicationContext context = run()) {
            assertThat(context.getBean(VoiceSettings.class).enabled()).isFalse();
            assertThat(context.getBean(TranscriptionPort.class).transcribe(CLIP, Instant.now().plusSeconds(5)))
                    .isEqualTo(new TranscriptionPort.Result.Failed(TranscriptionPort.Failure.ERROR, 0));
            assertThat(context.getBean(MediaDownloader.class)).isNotNull();
        }
    }

    /** Encendida arranca sin buscar credenciales: se piden la primera vez que haga falta un token. */
    @Test
    void encendidaConSuProyectoArrancaConChirp3() {
        try (ConfigurableApplicationContext context = run("assistant.voice.enabled=true",
                "assistant.voice.transcription.project=acme-prueba")) {
            assertThat(context.getBean(VoiceSettings.class).enabled()).isTrue();
            assertThat(context.getBean(TranscriptionPort.class)).isInstanceOf(ChirpTranscriptionAdapter.class);
        }
    }

    /** Los topes de gasto salen de assistant.voice.limits; sin el bloque, los decididos por Pablo. */
    @Test
    void losTopesDeGastoSeConfiguran() throws IOException {
        StandardEnvironment env = EuEndpointsTest.defaults();
        assertThat(env.getProperty("assistant.voice.limits.monthly-budget-eur")).isEqualTo("3");
        assertThat(env.getProperty("assistant.voice.limits.demo-monthly-budget-eur")).isEqualTo("0.5");
        assertThat(env.getProperty("assistant.voice.limits.contact-seconds-per-day")).isEqualTo("600");
        assertThat(env.getProperty("assistant.voice.limits.demo-notes-per-day")).isEqualTo("10");

        try (ConfigurableApplicationContext context = run("assistant.voice.limits.monthly-budget-eur=5",
                "assistant.voice.limits.contact-seconds-per-day=300", "assistant.voice.limits.demo-notes-per-day=4")) {
            VoiceSettings.Limits limits = context.getBean(VoiceSettings.class).limits();
            assertThat(limits.monthlyBudgetEur()).isEqualByComparingTo("5");
            assertThat(limits.contactSecondsPerDay()).isEqualTo(300);
            assertThat(limits.demoNotesPerDay()).isEqualTo(4);
            assertThat(limits.demoMonthlyBudgetEur()).as("lo que no se toca, por defecto").isEqualByComparingTo("0.50");
            assertThat(limits.maxNote()).isEqualTo(java.time.Duration.ofSeconds(58));
        }
    }

    /**
     * Encender el interruptor general no enciende la voz de ningún negocio: cada uno tiene el suyo (en memoria, la
     * lista assistant.voice.businesses; con Firestore, el documento que escribe voz-entrante.sh).
     */
    @Test
    void conElInterruptorGeneralEncendidoCadaNegocioTieneElSuyo() {
        try (ConfigurableApplicationContext context = run("assistant.voice.enabled=true",
                "assistant.voice.transcription.project=acme-prueba")) {
            assertThat(context.getBean(VoiceSwitch.class).on(new BusinessId("estudio-nora"))).isFalse();
        }
        try (ConfigurableApplicationContext context = run("assistant.voice.enabled=true",
                "assistant.voice.transcription.project=acme-prueba", "assistant.voice.businesses=estudio-nora")) {
            assertThat(context.getBean(VoiceSwitch.class).on(new BusinessId("estudio-nora"))).isTrue();
            assertThat(context.getBean(VoiceSwitch.class).on(new BusinessId("otro-negocio"))).isFalse();
        }
    }

    /**
     * La voz para todos (assistant.voice.default-on, ASSISTANT_VOICE_DEFAULT_ON): quien no tiene interruptor propio,
     * encendido, también una demo recién subida. Por defecto no va: sin la variable, cada negocio sigue con el suyo.
     */
    @Test
    void conLaVozParaTodosQuienNoTieneInterruptorVaEncendido() throws IOException {
        try (ConfigurableApplicationContext context = run("assistant.voice.enabled=true",
                "assistant.voice.transcription.project=acme-prueba", "assistant.voice.default-on=true")) {
            assertThat(context.getBean(VoiceSwitch.class).on(new BusinessId("estudio-nora"))).isTrue();
            assertThat(context.getBean(VoiceSwitch.class).on(new BusinessId("demo-peluqueria-lola-k7q3x9"))).isTrue();
        }
        StandardEnvironment env = EuEndpointsTest.defaults();
        assertThat(env.getProperty("assistant.voice.default-on")).as("apagada si no se pide").isEqualTo("false");
    }

    @Test
    void encendidaSinProyectoNoArranca() {
        assertThatThrownBy(() -> run("assistant.voice.enabled=true").close()).hasStackTraceContaining("GCP_PROJECT");
    }

    /** Por esa dirección viaja el token de la cuenta de servicio: nunca sin cifrar. */
    @Test
    void conUnaDireccionDeTranscripcionQueNoEsHttpsNoArranca() {
        assertThatThrownBy(() -> run("assistant.voice.enabled=true", "assistant.voice.transcription.project=acme-prueba",
                "assistant.voice.transcription.base-url=http://eu-speech.googleapis.com").close())
                .hasStackTraceContaining("tiene que ser https");
    }

    /**
     * A esa dirección van el audio y el token de la cuenta de servicio: solo vale Speech-to-Text de Google en la UE
     * (la multirregión eu o una región europea). Un dominio que solo se le parece, no.
     */
    @Test
    void conUnaDireccionDeTranscripcionQueNoEsLaDeGoogleEnLaUeNoArranca() {
        for (String url : List.of(
                "https://eu-speech.googleapis.com.evil.example",
                "https://eu-speech.googleapis.com@evil.example",
                "https://evil.example/eu-speech.googleapis.com",
                "https://eu-speech.googleapis.com:8443",
                "https://eu-speech.googleapis.com/otra/ruta",
                "https://eu-speech.googleapis.com/",
                "https://eu-speech.googleapis.com?x=1",
                "https:eu-speech.googleapis.com",
                "https://speech.googleapis.com",
                "https://us-speech.googleapis.com",
                "https://europe-west4-speech.googleapis.com.evil.example",
                "https://EU-SPEECH.googleapis.com.",
                "https://localhost",
                "http://localhost.evil.example:8080",
                "http://user@localhost:8080")) {
            assertThatThrownBy(() -> run("assistant.voice.enabled=true", "assistant.voice.transcription.project=acme-prueba",
                    "assistant.voice.transcription.base-url=" + url).close())
                    .as(url).hasStackTraceContaining("assistant.voice.transcription.base-url");
        }
    }

    @Test
    void conLaDireccionDeUnaRegionEuropeaDeGoogleArranca() {
        for (String url : List.of("https://eu-speech.googleapis.com", "https://europe-west4-speech.googleapis.com", "http://localhost:8080", "http://127.0.0.1:8080")) {
            try (ConfigurableApplicationContext context = run("assistant.voice.enabled=true",
                    "assistant.voice.transcription.project=acme-prueba", "assistant.voice.transcription.base-url=" + url)) {
                assertThat(context.getBean(TranscriptionPort.class)).as(url).isInstanceOf(ChirpTranscriptionAdapter.class);
            }
        }
    }

    @Test
    void conUnDominioDeDescargaQueNoEsUnDominioNoArranca() {
        assertThatThrownBy(() -> run("assistant.voice.download.hosts[0]=https://lookaside.fbsbx.com/").close())
                .hasStackTraceContaining("descarga de medios");
    }

    @Configuration
    static class Providers {

        @Bean
        List<AiProvider> aiProviders() {
            return List.of(new FakeAiProvider("claude-vertex"));
        }
    }
}
