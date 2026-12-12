package com.pablocoviza.assistant.infrastructure.config;

import com.pablocoviza.assistant.application.port.out.AgendaPort;
import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.port.out.BusinessRepository;
import com.pablocoviza.assistant.application.port.out.ConsentRepository;
import com.pablocoviza.assistant.application.port.out.ContactActivityRepository;
import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.application.service.booking.ReminderService;
import com.pablocoviza.assistant.driven.gcp.GoogleIdTokenAuthenticator;
import com.pablocoviza.assistant.driving.internal.TickAuthenticator;
import com.pablocoviza.assistant.driving.internal.TickEnabled;
import java.time.Clock;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;

/**
 * El tick de los recordatorios (assistant.tick), solo si está encendido. Encendido sin audiencia o sin la cuenta
 * que lo llama, la app no arranca y el mensaje dice qué.
 */
@Configuration
@Conditional(TickEnabled.class)
public class TickConfiguration {

    @Bean
    TickAuthenticator tickAuthenticator(AssistantProperties properties) {
        AssistantProperties.Tick tick = properties.tick();
        try {
            return new GoogleIdTokenAuthenticator(tick == null ? null : tick.audience(), tick == null ? null : tick.caller());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("assistant.tick está encendido: " + e.getMessage()
                    + " (TICK_AUDIENCE y TICK_CALLER, infra/README.md, paso 16)");
        }
    }

    @Bean
    ReminderService reminderService(AgendaPort agenda, BusinessRepository businesses, ConsentRepository consents,
            ContactActivityRepository activity, UsageRepository usage, WhatsAppSender sender, AttentionTelemetry telemetry,
            Clock clock, AssistantProperties properties) {
        return new ReminderService(agenda, businesses, consents, activity, usage, sender, telemetry, clock,
                ZoneId.of(properties.zone()), properties.reply().window());
    }
}
