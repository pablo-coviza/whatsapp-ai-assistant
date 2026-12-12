package com.pablocoviza.assistant.infrastructure.config;

import com.pablocoviza.assistant.application.port.out.AgendaPort;
import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.port.out.BusinessMailer;
import com.pablocoviza.assistant.application.port.out.BusinessRepository;
import com.pablocoviza.assistant.application.port.out.ContactActivityRepository;
import com.pablocoviza.assistant.application.port.out.ContactPauseRepository;
import com.pablocoviza.assistant.application.port.out.ConversationRepository;
import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.application.service.BusinessControls;
import com.pablocoviza.assistant.application.service.Pseudonymizer;
import com.pablocoviza.assistant.application.service.panel.PanelLinks;
import com.pablocoviza.assistant.application.service.panel.PanelService;
import com.pablocoviza.assistant.application.settings.ConversationSettings;
import com.pablocoviza.assistant.application.settings.PanelSettings;
import com.pablocoviza.assistant.driven.notification.ScalewayBusinessMailer;
import com.pablocoviza.assistant.driving.panel.PanelEnabled;
import java.time.Clock;
import java.time.ZoneId;
import java.util.concurrent.ExecutorService;
import java.util.Base64;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;

/**
 * El panel del negocio (assistant.panel), solo si está encendido. Encendido, si le falta algo (la clave de los
 * enlaces en assistant-secrets, o el correo apagado: sin él no hay enlace que mandar), la app no arranca y el
 * mensaje dice qué.
 */
@Configuration
@Conditional(PanelEnabled.class)
public class PanelConfiguration {

    @Bean
    PanelSettings panelSettings(AssistantProperties properties) {
        try {
            return settings(require(properties), properties.telemetry().environment());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("assistant.panel está encendido: " + e.getMessage());
        }
    }

    /** Los ajustes del panel en ese entorno (dev, stg o prd), con todas sus validaciones. */
    static PanelSettings settings(AssistantProperties.Panel panel, String environment) {
        return new PanelSettings(panel.host(), panel.publicUrl(environment));
    }

    @Bean
    PanelLinks panelLinks(AssistantProperties properties) {
        byte[] key;
        try {
            key = Base64.getDecoder().decode(require(properties).linkKey());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("assistant.panel.link-key no está en base64");
        }
        if (key.length < PanelLinks.MIN_KEY_BYTES) {
            throw new IllegalStateException("assistant.panel.link-key tiene que tener 32 bytes o más (openssl rand -base64 32)");
        }
        return new PanelLinks(key);
    }

    /** El enlace sale por el mismo correo de los avisos, en el mismo hilo y con resultado. */
    @Bean
    BusinessMailer businessMailer(AssistantProperties properties) {
        return AssistantConfiguration.emailClient(properties)
                .<BusinessMailer>map(ScalewayBusinessMailer::new)
                .orElseThrow(() -> new IllegalStateException(
                        "assistant.panel está encendido: hace falta el correo (assistant.email.enabled) para mandar el enlace"));
    }

    @Bean
    PanelService panelService(BusinessRepository businesses, PanelLinks links, UsageRepository usage, BusinessMailer mailer,
            AgendaPort agenda, BusinessControls controls, ContactPauseRepository contactPauses,
            ContactActivityRepository activity, WhatsAppSender sender, Pseudonymizer pseudonymizer,
            ConversationRepository conversations, ConversationSettings conversation, AttentionTelemetry telemetry,
            Clock clock, AssistantProperties properties, ExecutorService executor) {
        return new PanelService(businesses, links, usage, mailer, agenda, controls, contactPauses, activity, sender,
                pseudonymizer, conversations, conversation, telemetry, clock, ZoneId.of(properties.zone()), executor);
    }

    private static AssistantProperties.Panel require(AssistantProperties properties) {
        AssistantProperties.Panel p = properties.panel();
        if (p == null) {
            throw new IllegalStateException("assistant.panel está encendido: falta el bloque assistant.panel");
        }
        if (p.linkKey() == null || p.linkKey().isBlank()) {
            throw new IllegalStateException("assistant.panel está encendido: falta link-key en assistant-secrets (panel-prd.sh clave)");
        }
        return p;
    }
}
