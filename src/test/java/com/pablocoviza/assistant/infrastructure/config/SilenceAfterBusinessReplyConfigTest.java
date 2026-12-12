package com.pablocoviza.assistant.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.AssistantApplication;
import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.port.out.BusinessRepository;
import com.pablocoviza.assistant.support.FakeAiProvider;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** silence-after-business-reply: el valor global, el de cada negocio y los que la app no acepta. */
class SilenceAfterBusinessReplyConfigTest {

    private static ConfigurableApplicationContext run(String... properties) {
        return runWithProfile("test", properties);
    }

    /** El perfil silencio (src/test/resources) pone el silencio del negocio desde test.silence. */
    private static ConfigurableApplicationContext runWithBusinessSilence(String silence) {
        return runWithProfile("silencio", "test.silence=" + silence);
    }

    private static ConfigurableApplicationContext runWithProfile(String profile, String... properties) {
        return new SpringApplicationBuilder(AssistantApplication.class, Providers.class)
                .web(WebApplicationType.NONE)
                .profiles("test", profile)
                // Argumentos de línea de comandos: mandan sobre los ficheros de configuración.
                .run(java.util.Arrays.stream(properties).map(property -> "--" + property).toArray(String[]::new));
    }

    private static Duration silenceOf(ConfigurableApplicationContext context) {
        return context.getBean(BusinessRepository.class).findByPhoneNumberId("1234567890").orElseThrow()
                .silenceAfterBusinessReply();
    }

    @Test
    void sinNadaEnLaFichaSonLas12HorasDelValorGlobal() {
        try (ConfigurableApplicationContext context = run()) {
            assertThat(silenceOf(context)).isEqualTo(Duration.ofHours(12));
        }
    }

    @Test
    void elValorGlobalSePuedeCambiar() {
        try (ConfigurableApplicationContext context = run("assistant.silence-after-business-reply=3h")) {
            assertThat(silenceOf(context)).isEqualTo(Duration.ofHours(3));
        }
    }

    @Test
    void cadaNegocioPuedeTenerElSuyo() {
        try (ConfigurableApplicationContext context = runWithBusinessSilence("90m")) {
            assertThat(silenceOf(context)).isEqualTo(Duration.ofMinutes(90));
        }
        try (ConfigurableApplicationContext context = runWithBusinessSilence("0")) {
            assertThat(silenceOf(context)).isZero();
        }
    }

    @Test
    void laAppNoArrancaConUnSilencioNegativoOMasLargoDeSieteDias() {
        assertThatThrownBy(() -> runWithBusinessSilence("8d").close())
                .hasStackTraceContaining("estudio-nora");
        assertThatThrownBy(() -> runWithBusinessSilence("-1h").close())
                .hasStackTraceContaining("estudio-nora");
        assertThatThrownBy(() -> run("assistant.silence-after-business-reply=30d").close())
                .hasStackTraceContaining("estudio-nora");
    }

    @Configuration
    static class Providers {

        @Bean
        List<AiProvider> aiProviders() {
            return List.of(new FakeAiProvider("claude-vertex"));
        }
    }
}
