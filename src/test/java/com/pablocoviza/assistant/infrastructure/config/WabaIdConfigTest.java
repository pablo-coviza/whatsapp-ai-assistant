package com.pablocoviza.assistant.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.AssistantApplication;
import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.port.out.BusinessRepository;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.support.FakeAiProvider;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * waba-id de la ficha: la cuenta de WhatsApp de la que cuelga el número, con la que se unen los account_update de Meta
 * a su negocio. Opcional; si viene, son dígitos (de 6 a 20), y el marcador sin sustituir tiene su propio mensaje.
 */
class WabaIdConfigTest {

    private static ConfigurableApplicationContext run(String waba) {
        return new SpringApplicationBuilder(AssistantApplication.class, Providers.class)
                .web(WebApplicationType.NONE)
                .profiles("test", "waba")
                // Argumentos de línea de comandos: mandan sobre los ficheros de configuración.
                .run("--test.waba=" + waba);
    }

    private static List<Business> businessesOf(ConfigurableApplicationContext context, String waba) {
        return context.getBean(BusinessRepository.class).findByWabaId(waba);
    }

    @Test
    void laFichaConWabaIdUneLosAvisosDeSuCuentaConSuNegocio() {
        try (ConfigurableApplicationContext context = run("100000000000999")) {
            assertThat(businessesOf(context, "100000000000999")).singleElement()
                    .satisfies(business -> assertThat(business.wabaId()).isEqualTo("100000000000999"));
            assertThat(businessesOf(context, "999999999")).isEmpty();
        }
    }

    @Test
    void sinWabaIdOEnBlancoElNegocioNoTieneCuenta() {
        try (ConfigurableApplicationContext context = run("")) {
            assertThat(context.getBean(BusinessRepository.class).findByPhoneNumberId("1234567890").orElseThrow().wabaId())
                    .isNull();
            assertThat(businessesOf(context, "")).isEmpty();
        }
    }

    @Test
    void admiteDeSeisADeVeinteDigitos() {
        try (ConfigurableApplicationContext context = run("123456")) {
            assertThat(businessesOf(context, "123456")).hasSize(1);
        }
        try (ConfigurableApplicationContext context = run("12345678901234567890")) {
            assertThat(businessesOf(context, "12345678901234567890")).hasSize(1);
        }
    }

    @Test
    void elMarcadorSinSustituirNoArrancaYDiceQueLoRellenaElScript() {
        assertThatThrownBy(() -> run("<waba-id>").close())
                .hasStackTraceContaining("estudio-nora")
                .hasStackTraceContaining("<waba-id>")
                .hasStackTraceContaining("sin sustituir")
                .hasStackTraceContaining("el script lo rellena al cerrar el alta");
    }

    @Test
    void unWabaIdQueNoSonDigitosNoArranca() {
        for (String invalid : List.of("12345", "123456789012345678901", "10000000000099x", "abc", "-123456", "1000 0000")) {
            assertThatThrownBy(() -> run(invalid).close()).as(invalid)
                    .hasStackTraceContaining("estudio-nora").hasStackTraceContaining("waba-id")
                    .hasStackTraceContaining("no es válido");
        }
    }

    @Configuration
    static class Providers {

        @Bean
        List<AiProvider> aiProviders() {
            return List.of(new FakeAiProvider("claude-vertex"));
        }
    }
}
