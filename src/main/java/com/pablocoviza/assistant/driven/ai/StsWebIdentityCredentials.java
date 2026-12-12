package com.pablocoviza.assistant.driven.ai;

import com.pablocoviza.assistant.application.port.out.GoogleIdTokens;
import java.net.URI;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import software.amazon.awssdk.auth.credentials.AnonymousCredentialsProvider;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.StsClientBuilder;
import software.amazon.awssdk.services.sts.auth.StsAssumeRoleWithWebIdentityCredentialsProvider;
import software.amazon.awssdk.services.sts.model.AssumeRoleWithWebIdentityRequest;

/**
 * Las credenciales de AWS del asistente para llamar a Claude en Bedrock (plan B de la IA, infra/README.md, paso 19),
 * sin ninguna clave de AWS guardada en el asistente, en el código ni en un secreto (arquitectura 5.2, prioridad 2):
 * Cloud Run le pide a Google un token de identidad de su cuenta de servicio y se lo cambia a AWS STS por credenciales
 * temporales del rol de infra/aws/bedrock (AssumeRoleWithWebIdentity). Ese rol solo se deja asumir al token de esa
 * cuenta (condición sub) pedido para la audiencia del asistente (condición oaud), y solo permite llamar a un modelo.
 *
 * <p>AssumeRoleWithWebIdentity no necesita credenciales previas (AWS STS, API Reference): el cliente de STS va con
 * credenciales anónimas. Las credenciales duran una hora (DurationSeconds, de 900 a 43200 s) y el proveedor las
 * renueva él solo cuando van a caducar, pidiendo un token de Google nuevo en cada renovación (refreshRequest es un
 * Supplier, no una petición fija). Sin hilo de refresco en segundo plano: la renovación ocurre en la primera llamada que
 * las necesite, y un asistente sin tráfico no llama a Google ni a AWS.
 */
public final class StsWebIdentityCredentials {

    /** El nombre de la sesión que AWS apunta en su registro (CloudTrail); sin datos de nadie. */
    static final String SESSION_NAME = "wa-entrada";
    static final int SESSION_SECONDS = 3600;
    /** Cada intento a STS, y todos juntos: la cadena de IA espera 8 s por proveedor y Cloud Run corta a los 10 s. */
    private static final Duration ATTEMPT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration CALL_TIMEOUT = Duration.ofSeconds(5);
    /**
     * Lo que se espera a Google por el token de identidad (el servidor de metadatos de Cloud Run): sin esto, un Google
     * colgado dejaba la llamada a Bedrock fuera de los 8 s del proveedor (revisión del 29/10/2026, resiliencia).
     */
    static final Duration TOKEN_TIMEOUT = Duration.ofSeconds(3);

    private StsWebIdentityCredentials() {
    }

    /**
     * stsEndpointOrNull: solo para los tests (un STS local); null o vacío, el endpoint de STS de la región.
     * La región es la de Bedrock: STS se llama en su endpoint regional (sts.eu-west-1.amazonaws.com), no en uno global.
     */
    public static AwsCredentialsProvider provider(
            Region region, String roleArn, String audience, GoogleIdTokens idTokens, URI stsEndpointOrNull) {
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(roleArn, "roleArn");
        Objects.requireNonNull(audience, "audience");
        Objects.requireNonNull(idTokens, "idTokens");
        StsClientBuilder sts = StsClient.builder()
                .region(region)
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .credentialsProvider(AnonymousCredentialsProvider.create())
                .overrideConfiguration(config -> config
                        .apiCallAttemptTimeout(ATTEMPT_TIMEOUT)
                        .apiCallTimeout(CALL_TIMEOUT));
        if (stsEndpointOrNull != null) {
            sts.endpointOverride(stsEndpointOrNull);
        }
        return StsAssumeRoleWithWebIdentityCredentialsProvider.builder()
                .stsClient(sts.build())
                .asyncCredentialUpdateEnabled(false)
                .refreshRequest(() -> AssumeRoleWithWebIdentityRequest.builder()
                        .roleArn(roleArn)
                        .roleSessionName(SESSION_NAME)
                        .webIdentityToken(idTokenWithin(idTokens, audience, TOKEN_TIMEOUT))
                        .durationSeconds(SESSION_SECONDS)
                        .build())
                .build();
    }

    /** El token de Google, o un error si no llega en el plazo; el hilo que lo espera se interrumpe. */
    static String idTokenWithin(GoogleIdTokens idTokens, String audience, Duration timeout) {
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        Future<String> token = executor.submit(() -> idTokens.idToken(audience));
        try {
            return token.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new IllegalStateException("Google no ha dado el token de identidad en " + timeout.toSeconds() + " s", e);
        } catch (ExecutionException e) {
            throw e.getCause() instanceof RuntimeException cause
                    ? cause
                    : new IllegalStateException("No se ha podido pedir el token de identidad a Google", e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrumpido esperando el token de identidad de Google", e);
        } finally {
            executor.shutdownNow();
        }
    }
}
