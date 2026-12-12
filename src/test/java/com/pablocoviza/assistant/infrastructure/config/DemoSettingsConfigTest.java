package com.pablocoviza.assistant.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.AssistantApplication;
import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.port.out.BusinessRepository;
import com.pablocoviza.assistant.application.service.DemoResolver;
import com.pablocoviza.assistant.application.service.Pseudonymizer;
import com.pablocoviza.assistant.application.settings.DemoSettings;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.support.FakeAiProvider;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * La demo por contacto al arrancar (docs/demo-por-contacto.md): el negocio base es el único con demo: true; sin ninguno,
 * apagada; con más de uno, o con un negocio que se llame «demo-…», no arranca. Los ajustes salen de assistant.demo,
 * también el gasto de las demos y la caducidad de sus perfiles.
 */
class DemoSettingsConfigTest {

    private static ConfigurableApplicationContext run(String... args) {
        return runWith(new String[] {"test", "demo"}, args);
    }

    private static ConfigurableApplicationContext runWith(String[] profiles, String... args) {
        return new SpringApplicationBuilder(AssistantApplication.class, Providers.class)
                .web(WebApplicationType.NONE)
                .profiles(profiles)
                .run(args);
    }

    @Test
    void conUnNegocioConDemoTrueEsElBaseYTomaLosAjustesDeApplicationYml() {
        try (ConfigurableApplicationContext context = run()) {
            DemoSettings settings = context.getBean(DemoSettings.class);

            assertThat(settings.baseBusiness()).isEqualTo(new BusinessId("barberia-norte"));
            assertThat(settings.enabled()).isTrue();
            assertThat(settings.linkTtl()).isEqualTo(Duration.ofDays(7));
            // El gasto y la caducidad que decidió Pablo el 5/11/2026: 2 € por demo, 20 € entre todas, 30 días por perfil.
            // Los 2 € son el techo: con el tope duro al 200 %, el presupuesto (el 100 %, el modo corto) es 1 €.
            assertThat(settings.monthlyBudgetEur()).isEqualByComparingTo("1");
            assertThat(settings.totalMonthlyBudgetEur()).isEqualByComparingTo("20");
            assertThat(settings.profileTtl()).isEqualTo(Duration.ofDays(30));
            // El saludo solo invita a pedir una cita cuando la ficha de la demo lleva agenda (6/11/2026).
            assertThat(settings.greeting()).isEqualTo("Esto es una demo de tu asistente: pregúntame lo que te preguntan tus"
                    + " clientes.");
            assertThat(settings.greetingWithAgenda()).isEqualTo("Esto es una demo de tu asistente: pregúntame lo que te"
                    + " preguntan tus clientes o pide una cita.");
            // Los textos de la demo donde un negocio de verdad se callaría, de application.yml: cuentan qué haría el
            // asistente de verdad y que la demo sigue. Sin «¡» (CLAUDE.md).
            assertThat(settings.handoffReply()).isEqualTo("En el asistente de verdad, aquí te avisaría por correo y me"
                    + " callaría en este chat hasta que contestaras tú. Como es una demo, sigo aquí: pregúntame lo que quieras.");
            assertThat(settings.handoffReplyComplaint()).startsWith("Siento que haya pasado eso. En el asistente de verdad,")
                    .endsWith("Como es una demo, sigo aquí.");
            assertThat(settings.handoffReplyHealth()).startsWith("Esto es mejor que lo conteste una persona, no yo.")
                    .endsWith("Como es una demo, sigo aquí: pregúntame otra cosa.");
            assertThat(settings.unknownReply()).startsWith("Esto no lo sé seguro y prefiero no inventármelo. En el asistente"
                    + " de verdad, esta pregunta te llegaría por correo").endsWith("Como es una demo, sigo aquí: pregúntame otra cosa.");
            assertThat(List.of(settings.greeting(), settings.greetingWithAgenda(), settings.handoffReply(),
                    settings.handoffReplyComplaint(), settings.handoffReplyHealth(), settings.unknownReply()))
                    .allSatisfy(text -> assertThat(text).doesNotContain("¡"));
            DemoResolver resolver = context.getBean(DemoResolver.class);
            BusinessRepository businesses = context.getBean(BusinessRepository.class);
            assertThat(resolver.appliesTo(businesses.findById(new BusinessId("barberia-norte")).orElseThrow())).isTrue();
            assertThat(resolver.appliesTo(businesses.findById(new BusinessId("estudio-nora")).orElseThrow())).isFalse();
            // Los negocios virtuales tienen su clave derivada: la app puede seudonimizar en ellos sin una clave más.
            assertThat(context.getBean(Pseudonymizer.class).pseudonymOf(new BusinessId("demo-peluqueria-lola"),
                    new ContactId("34600000001"))).isNotNull();
        }
    }

    /**
     * La demo pública es el negocio base, sin app: no se calla con quien la prueba (decidido por Pablo el 21/11/2026).
     * Y lo que se contesta a un tema de salud en un negocio sin app está en application.yml, sin «¡».
     */
    @Test
    void laDemoPublicaEsElNegocioBaseSinAppYLaRespuestaDeSaludSinAppEstaEnLaConfiguracion() {
        try (ConfigurableApplicationContext context = run()) {
            com.pablocoviza.assistant.domain.model.Business norte = context.getBean(BusinessRepository.class)
                    .findById(new BusinessId("barberia-norte")).orElseThrow();

            assertThat(context.getBean(DemoResolver.class).appliesTo(norte)).isTrue();
            assertThat(norte.whatsappApp()).isFalse();
            assertThat(context.getBean(AssistantProperties.class).reply().handoffReplyHealthNoApp())
                    .isEqualTo("Esto es mejor que lo hables con una persona de {negocio}, en el local o por teléfono. Para"
                            + " lo demás, sigo aquí.")
                    .doesNotContain("¡");
        }
    }

    @Test
    void sinNingunNegocioConDemoLaDemoPorContactoEstaApagada() {
        try (ConfigurableApplicationContext context = runWith(new String[] {"test"})) {
            DemoSettings settings = context.getBean(DemoSettings.class);

            assertThat(settings.baseBusiness()).isNull();
            assertThat(settings.enabled()).isFalse();
            assertThat(context.getBean(DemoResolver.class).appliesTo(
                    context.getBean(BusinessRepository.class).findById(new BusinessId("estudio-nora")).orElseThrow())).isFalse();
            // Y sin base, un negocio «demo-…» no tiene clave: nada deriva de nada.
            assertThatThrownBy(() -> context.getBean(Pseudonymizer.class).pseudonymOf(new BusinessId("demo-peluqueria-lola"),
                    new ContactId("34600000001"))).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void conMasDeUnNegocioConDemoTrueNoArranca() {
        assertThatThrownBy(() -> runWith(new String[] {"test", "demodoble"}).close())
                .hasStackTraceContaining("Solo un negocio puede llevar demo: true")
                .hasStackTraceContaining("barberia-norte").hasStackTraceContaining("barberia-sur");
    }

    @Test
    void conDemoUnNegocioDeLasFichasNoPuedeLlamarseDemoGuion() {
        assertThatThrownBy(() -> runWith(new String[] {"test", "demoprefijo"}).close())
                .hasStackTraceContaining("demo-sorpresa").hasStackTraceContaining("prefijo de las demos por contacto");
    }

    @Test
    void elVinculoTieneQueSerPositivoYDeUnMesComoMucho() {
        for (String ttl : List.of("0s", "-1h", "31d")) {
            assertThatThrownBy(() -> run("--assistant.demo.link-ttl=" + ttl).close()).as(ttl)
                    .hasStackTraceContaining("link-ttl");
        }
        try (ConfigurableApplicationContext context = run("--assistant.demo.link-ttl=30d",
                "--assistant.demo.greeting=Hola, esto es una demo.",
                "--assistant.demo.greeting-with-agenda=Hola, esto es una demo con citas.")) {
            assertThat(context.getBean(DemoSettings.class).linkTtl()).isEqualTo(Duration.ofDays(30));
            assertThat(context.getBean(DemoSettings.class).greeting()).isEqualTo("Hola, esto es una demo.");
            assertThat(context.getBean(DemoSettings.class).greetingWithAgenda()).isEqualTo("Hola, esto es una demo con citas.");
        }
    }

    /** El presupuesto de cada demo es positivo; el de todas, no menor que el de una; la caducidad, positiva. */
    @Test
    void elGastoYLaCaducidadDeLasDemosSeValidanAlArrancar() {
        for (String budget : List.of("0", "-1")) {
            assertThatThrownBy(() -> run("--assistant.demo.monthly-budget-eur=" + budget).close()).as(budget)
                    .hasStackTraceContaining("monthly-budget-eur");
        }
        assertThatThrownBy(() -> run("--assistant.demo.total-monthly-budget-eur=0.99").close())
                .as("menos que lo de una sola demo").hasStackTraceContaining("total-monthly-budget-eur");
        for (String ttl : List.of("0s", "-1d")) {
            assertThatThrownBy(() -> run("--assistant.demo.profile-ttl=" + ttl).close()).as(ttl)
                    .hasStackTraceContaining("profile-ttl");
        }
        try (ConfigurableApplicationContext context = run("--assistant.demo.monthly-budget-eur=3",
                "--assistant.demo.total-monthly-budget-eur=3", "--assistant.demo.profile-ttl=45d")) {
            DemoSettings settings = context.getBean(DemoSettings.class);
            assertThat(settings.monthlyBudgetEur()).isEqualByComparingTo("3");
            assertThat(settings.totalMonthlyBudgetEur()).as("igual que el de una vale").isEqualByComparingTo("3");
            assertThat(settings.profileTtl()).isEqualTo(Duration.ofDays(45));
        }
    }

    @Test
    void elSaludoNoPuedeEstarVacio() {
        assertThatThrownBy(() -> run("--assistant.demo.greeting=").close()).hasStackTraceContaining("greeting");
        assertThatThrownBy(() -> run("--assistant.demo.greeting-with-agenda=").close())
                .hasStackTraceContaining("greetingWithAgenda");
    }

    @Configuration
    static class Providers {

        @Bean
        List<AiProvider> aiProviders() {
            return List.of(new FakeAiProvider("claude-vertex"));
        }
    }
}
