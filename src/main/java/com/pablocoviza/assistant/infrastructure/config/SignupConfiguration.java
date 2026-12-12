package com.pablocoviza.assistant.infrastructure.config;

import com.pablocoviza.assistant.application.port.in.SignupUseCase;
import com.pablocoviza.assistant.application.port.out.AccountDisconnectionRepository;
import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.port.out.BusinessRepository;
import com.pablocoviza.assistant.application.port.out.MetaGraphApi;
import com.pablocoviza.assistant.application.port.out.OperatorNotifier;
import com.pablocoviza.assistant.application.port.out.SignupStore;
import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.application.service.Invitations;
import com.pablocoviza.assistant.application.service.SignupService;
import com.pablocoviza.assistant.application.settings.SignupSettings;
import com.pablocoviza.assistant.driven.gcp.GoogleAccessTokens;
import com.pablocoviza.assistant.driven.gcp.SecretManagerSignupStore;
import com.pablocoviza.assistant.driven.whatsapp.WhatsAppCloudApiSender;
import com.pablocoviza.assistant.driven.whatsapp.WhatsAppGraphApiClient;
import com.pablocoviza.assistant.driving.signup.SignupEnabled;
import java.time.Clock;
import java.util.Base64;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;

/**
 * El alta con Embedded Signup (assistant.signup), solo si está encendida. Encendida, si le falta algo (el id de
 * la app, el de la configuración de Embedded Signup, la clave de invitaciones o el proyecto del secreto «altas»),
 * la app no arranca y el mensaje dice qué.
 */
@Configuration
@Conditional(SignupEnabled.class)
public class SignupConfiguration {

    @Bean
    SignupSettings signupSettings(AssistantProperties properties) {
        AssistantProperties.Signup s = require(properties);
        String baseUrl = properties.whatsapp().apiBaseUrl();
        String version = baseUrl.substring(baseUrl.lastIndexOf('/') + 1);
        try {
            return new SignupSettings(properties.whatsapp().appId(), s.configId(), version, s.host());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("assistant.signup está encendido: " + e.getMessage());
        }
    }

    @Bean
    Invitations invitations(AssistantProperties properties) {
        byte[] key;
        try {
            key = Base64.getDecoder().decode(require(properties).invitationKey());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("assistant.signup.invitation-key no está en base64");
        }
        if (key.length < Invitations.MIN_KEY_BYTES) {
            throw new IllegalStateException("assistant.signup.invitation-key tiene que tener 32 bytes o más (openssl rand -base64 32)");
        }
        return new Invitations(key);
    }

    @Bean
    MetaGraphApi metaGraphApi(AssistantProperties properties) {
        return new WhatsAppGraphApiClient(WhatsAppCloudApiSender.restClient(properties.whatsapp().apiBaseUrl()),
                properties.whatsapp().appId(), properties.whatsapp().appSecret());
    }

    /** Las credenciales de la aplicación (en Cloud Run, sa-wa-entrada); los tests ponen las suyas. */
    @Bean
    GoogleAccessTokens googleAccessTokens() {
        return GoogleAccessTokens.applicationDefault();
    }

    @Bean
    SignupStore signupStore(AssistantProperties properties, GoogleAccessTokens tokens) {
        AssistantProperties.Signup s = require(properties);
        return new SecretManagerSignupStore(WhatsAppCloudApiSender.restClient(s.secretManagerBaseUrl()), tokens,
                s.secretProject(), s.secretName());
    }

    @Bean
    SignupUseCase signupUseCase(SignupSettings settings, Invitations invitations, MetaGraphApi graph, SignupStore store,
            BusinessRepository businesses, AccountDisconnectionRepository disconnections, UsageRepository usage,
            OperatorNotifier operatorNotifier, Clock clock, AttentionTelemetry telemetry) {
        return new SignupService(settings, invitations, graph, store, businesses, disconnections, usage,
                operatorNotifier, clock, telemetry);
    }

    private static AssistantProperties.Signup require(AssistantProperties properties) {
        AssistantProperties.Signup s = properties.signup();
        if (s == null) {
            throw new IllegalStateException("assistant.signup está encendido: falta el bloque assistant.signup");
        }
        if (isBlank(properties.whatsapp().appId())) {
            throw new IllegalStateException("assistant.signup está encendido: falta assistant.whatsapp.app-id (META_APP_ID)");
        }
        if (isBlank(s.configId())) {
            throw new IllegalStateException("assistant.signup está encendido: falta config-id (META_SIGNUP_CONFIG_ID)");
        }
        if (isBlank(s.invitationKey())) {
            throw new IllegalStateException("assistant.signup está encendido: falta invitation-key en assistant-secrets");
        }
        if (isBlank(s.secretProject()) || isBlank(s.secretName()) || isBlank(s.secretManagerBaseUrl())) {
            throw new IllegalStateException("assistant.signup está encendido: faltan secret-project, secret-name o"
                    + " secret-manager-base-url");
        }
        return s;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
