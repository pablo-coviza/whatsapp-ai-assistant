package com.pablocoviza.assistant.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.domain.agenda.AgendaSettings;
import com.pablocoviza.assistant.domain.agenda.BookableService;
import com.pablocoviza.assistant.domain.agenda.ReminderSettings;
import com.pablocoviza.assistant.domain.model.AnswerPlace;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessNotice;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.HandoffReason;
import java.io.IOException;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.FileSystemResource;

/** La ficha de Barbería Norte (config/demo-barberia-norte.yml), el negocio inventado de la demo pública. */
class DemoBarberiaNorteConfigTest {

    private static final FileSystemResource FICHA = new FileSystemResource("config/demo-barberia-norte.yml");

    /** Es un negocio de demostración: su agenda de pruebas arranca en producción, que es donde vive la demo. */
    @Test
    void arrancaEnProduccionPorqueEsDeDemostracion() throws IOException {
        AssistantProperties.BusinessConfig demo = Fichas.businesses(FICHA).getFirst();

        AgendaSettings agenda = AgendaSettingsFromConfig.settings(demo.id(), demo.agenda(), "prd", demo.demo());

        assertThat(demo.demo()).isTrue();
        assertThat(demo.id()).isEqualTo("barberia-norte");
        assertThat(demo.name()).isEqualTo("Barbería Norte");
        assertThat(demo.ownerEmail()).as("los avisos de la demo van a Pablo: así prueba PERSONA desde el móvil")
                .isEqualTo("owner@example.com");
        assertThat(agenda.services()).extracting(BookableService::name)
                .containsExactly("Corte caballero", "Corte y barba", "Corte de niño", "Barba");
        assertThat(demo.wabaId()).as("la demo no tiene alta: sin waba-id, a no ser que Pablo lo ponga a mano").isNull();
        assertThat(agenda.reminders()).as("la plantilla aprobada por Meta el 27/10 en la cuenta de la demo")
                .isEqualTo(new ReminderSettings("recordatorio_cita_v1", "es_ES"));
    }

    /**
     * El caso del 20/11/2026: la demo pública lleva el correo de Pablo como el del negocio y no tiene app de WhatsApp
     * (su número cuelga de la cuenta de Pablo). Con su ficha y la configuración de producción, sus avisos mandan al
     * panel, con la dirección pública y sin enlace mágico, y no a WhatsApp; y no le dicen a Pablo que hable con Pablo.
     */
    @Test
    void susAvisosMandanAlPanelDeProduccionYNoNombranAPablo() throws IOException {
        Business demo = AssistantConfiguration.businessFrom(Fichas.businesses(FICHA).getFirst(), Duration.ofHours(12), "prd");
        AssistantProperties.Panel panel = Binder.get(EuEndpointsTest.defaults())
                .bind("assistant.panel", AssistantProperties.Panel.class).get();
        AssistantProperties.Panel on = new AssistantProperties.Panel(true, panel.host(), "clave", panel.publicUrls());
        AnswerPlace place = new AnswerPlace(demo.whatsappApp(), AssistantConfiguration.panelAddress(on, "prd"));
        ContactPseudonym contact = new ContactPseudonym("seudonimoContacto01");

        assertThat(demo.ownerEmail()).isEqualTo("owner@example.com");
        assertThat(place).isEqualTo(new AnswerPlace(false, "pablocoviza.com/panel"));
        assertThat(new BusinessNotice.QuestionPending(contact, null, true).ownerText(place))
                .contains("Un cliente te ha mandado un enlace")
                .contains("Lo que ha mandado está en tu panel y se contesta desde ahí:\npablocoviza.com/panel")
                .doesNotContain("Entra en", "Pablo", "¡", "#");
        assertThat(new BusinessNotice.QuestionPending(contact).ownerText(place))
                .contains("Su pregunta está en tu panel y se contesta desde ahí:\npablocoviza.com/panel")
                .doesNotContain("Entra en", "Pablo", "¡", "#");
        assertThat(new BusinessNotice.HandoffRequested(contact, HandoffReason.PERSONA).ownerText(place))
                .contains("Contéstale desde tu panel:\npablocoviza.com/panel").doesNotContain("Entra en", "Pablo", "¡", "#");
    }

    /** Lo que la deja arrancar en producción es demo: true, y nada más. */
    @Test
    void sinDemoNoArrancaEnProduccion() throws IOException {
        String yaml = new String(FICHA.getContentAsByteArray()).replace("demo: true", "demo: false");
        AssistantProperties.BusinessConfig real = Fichas.businesses(new ByteArrayResource(yaml.getBytes())).getFirst();

        assertThat(real.demo()).isFalse();
        assertThatThrownBy(() -> AgendaSettingsFromConfig.settings(real.id(), real.agenda(), "prd", real.demo()))
                .hasMessageContaining("barberia-norte").hasMessageContaining("no puede arrancar en producción");
    }

    @Test
    void elPromptDiceLosMismosServiciosYPreciosQueLosMenusYQueEsUnaDemo() throws IOException {
        AssistantProperties.BusinessConfig demo = Fichas.businesses(FICHA).getFirst();
        AgendaSettings agenda = AgendaSettingsFromConfig.settings(demo.id(), demo.agenda(), "prd", demo.demo());

        Fichas.assertPromptMatchesMenus(demo, agenda);
        assertThat(demo.instructions()).contains("barbería inventada").contains("sus citas no son de verdad")
                .contains("pablocoviza.com");
        assertThat(demo.fallbackReply()).contains("demo");
    }
}
