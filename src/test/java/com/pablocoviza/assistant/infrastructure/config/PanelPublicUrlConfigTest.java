package com.pablocoviza.assistant.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.application.settings.PanelSettings;
import com.pablocoviza.assistant.domain.model.Business;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.io.ByteArrayResource;

/**
 * La dirección pública del panel por entorno (assistant.panel.public-urls) y el dato «tiene app de WhatsApp» de la
 * ficha (whatsapp-app): con los dos, los correos al negocio le mandan a donde puede contestar (20/11/2026).
 */
class PanelPublicUrlConfigTest {

    private static AssistantProperties.Panel defaults(boolean enabled) throws IOException {
        AssistantProperties.Panel panel = Binder.get(EuEndpointsTest.defaults())
                .bind("assistant.panel", AssistantProperties.Panel.class).get();
        return new AssistantProperties.Panel(enabled, panel.host(), "clave", panel.publicUrls());
    }

    /** Producción: pablocoviza.com/panel, del dominio del remitente de los correos (avisos.pablocoviza.com). */
    @Test
    void enProduccionLaDireccionPublicaEsLaDeLaWebDePablo() throws IOException {
        PanelSettings prd = PanelConfiguration.settings(defaults(true), "prd");

        assertThat(prd.publicUrl()).isEqualTo("https://pablocoviza.com/panel");
        assertThat(prd.host()).as("la página sigue contestando en run.app, que es a donde redirige la web").isNull();
        assertThat(AssistantConfiguration.panelAddress(defaults(true), "prd")).isEqualTo("pablocoviza.com/panel");
        assertThat(EuEndpointsTest.defaults().getProperty("assistant.email.from-address")).endsWith(".pablocoviza.com");
    }

    /** Staging y local no tienen: el enlace va al host de la petición y los avisos no nombran el panel. */
    @Test
    void losDemasEntornosNoTienenDireccionPublica() throws IOException {
        for (String environment : new String[] {"stg", "dev"}) {
            assertThat(PanelConfiguration.settings(defaults(true), environment).publicUrl()).as(environment).isNull();
            assertThat(AssistantConfiguration.panelAddress(defaults(true), environment)).as(environment).isNull();
        }
    }

    /** Con el panel apagado no se apunta ninguna consulta en él: los avisos no mandan a un panel vacío. */
    @Test
    void conElPanelApagadoLosAvisosNoNombranElPanel() throws IOException {
        assertThat(defaults(false).enabled()).isFalse();
        assertThat(AssistantConfiguration.panelAddress(defaults(false), "prd")).isNull();
        assertThat(AssistantConfiguration.panelAddress(null, "prd")).isNull();
    }

    @Test
    void unaDireccionPublicaMalEscritaNoArrancaYDiceCual() {
        AssistantProperties.Panel bad = new AssistantProperties.Panel(true, null, "clave", Map.of("prd", "pablocoviza.com/panel"));

        assertThatThrownBy(() -> AssistantConfiguration.panelAddress(bad, "prd")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("assistant.panel está encendido").hasMessageContaining("dirección pública del panel");
        assertThat(AssistantConfiguration.panelAddress(bad, "stg")).as("la de otro entorno no se mira").isNull();
    }

    /** whatsapp-app en la ficha: sin poner, el negocio no tiene app (lo prudente: el panel vale para todos). */
    @Test
    void laFichaDiceSiElNegocioTieneAppYSinPonerNoLaTiene() throws IOException {
        assertThat(business("").whatsappApp()).isFalse();
        assertThat(business("      whatsapp-app: false\n").whatsappApp()).isFalse();
        assertThat(business("      whatsapp-app: true\n").whatsappApp()).isTrue();
    }

    private static Business business(String extra) throws IOException {
        String yaml = """
                assistant:
                  businesses:
                    - id: estudio-nora
                      name: Estudio Nora
                      phone-number-id: "1234567890"
                      instructions: instrucciones
                      fallback-reply: respuesta fija
                """ + extra;
        return AssistantConfiguration.businessFrom(
                Fichas.businesses(new ByteArrayResource(yaml.getBytes(StandardCharsets.UTF_8))).getFirst(), Duration.ofHours(12), "prd");
    }
}
