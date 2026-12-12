package com.pablocoviza.assistant.infrastructure.config;

import com.anthropic.bedrock.backends.BedrockMantleBackend;
import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.vertex.backends.VertexBackend;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.genai.Client;
import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.port.out.GoogleIdTokens;
import com.pablocoviza.assistant.driven.ai.ClaudeAdapter;
import com.pablocoviza.assistant.driven.ai.GeminiAdapter;
import com.pablocoviza.assistant.driven.ai.StsWebIdentityCredentials;
import com.pablocoviza.assistant.driven.gcp.AdcGoogleIdTokens;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import software.amazon.awssdk.regions.Region;

/**
 * Monta los proveedores reales en el orden de la cadena: Claude en Vertex,
 * Gemini en Vertex y Claude en Bedrock, solo los activados. Sin claves en la
 * configuración: Google usa las credenciales por defecto (la cuenta de
 * servicio en Cloud Run) y AWS, el token de identidad de esa misma cuenta
 * cambiado por credenciales de una hora (StsWebIdentityCredentials).
 */
@Configuration
@Profile("!test")
public class AiProvidersConfiguration {

    public static final String CLAUDE_VERTEX = "claude-vertex";
    public static final String GEMINI_VERTEX = "gemini-vertex";
    public static final String CLAUDE_BEDROCK = "claude-bedrock";

    private static final String CLOUD_PLATFORM_SCOPE = "https://www.googleapis.com/auth/cloud-platform";
    /** arn:aws:iam::<cuenta de 12 cifras>:role/<nombre>, con ruta opcional. */
    private static final Pattern ROLE_ARN = Pattern.compile("^arn:aws:iam::[0-9]{12}:role/[A-Za-z0-9+=,.@_/-]+$");
    /** Como la validación de claude_bedrock_model en infra/modulos/servicio: el regional o su perfil de la UE, nada más. */
    private static final Pattern BEDROCK_MODEL = Pattern.compile("^(eu\\.)?anthropic\\.[a-z0-9][a-z0-9.:-]*$");
    /** Los cinco niveles de Anthropic; los mismos que admite el esquema del evento ia_intento (esfuerzo). */
    private static final Set<String> EFFORTS = Set.of("low", "medium", "high", "xhigh", "max");
    /** Los únicos sitios a los que puede ir Bedrock fuera de los tests: los endpoints de AWS de una región de la UE. */
    private static final Pattern BEDROCK_HOST = Pattern.compile("^bedrock-mantle\\.eu-[a-z0-9-]+\\.api\\.aws$");
    private static final Pattern STS_HOST = Pattern.compile("^sts\\.eu-[a-z0-9-]+\\.amazonaws\\.com$");

    @Bean
    List<AiProvider> aiProviders(AssistantProperties properties, GoogleIdTokens idTokens) {
        return providers(properties.ai(), properties.chain().requestTimeout(),
                AiProvidersConfiguration::applicationDefaultCredentials, idTokens);
    }

    /** Los id tokens de la cuenta de servicio de la aplicación; se piden con la primera llamada a Bedrock, no antes. */
    @Bean
    GoogleIdTokens googleIdTokens() {
        return AdcGoogleIdTokens.applicationDefault();
    }

    /**
     * credentials: las credenciales de Google de Vertex (las de la aplicación; los tests ponen unas falsas). idTokens:
     * de donde sale el token que se cambia por las credenciales de AWS.
     */
    static List<AiProvider> providers(
            AssistantProperties.Ai ai, Duration timeout, Supplier<GoogleCredentials> credentials, GoogleIdTokens idTokens) {
        List<AiProvider> providers = new ArrayList<>();
        if (ai.claudeVertex() != null && ai.claudeVertex().enabled()) {
            AssistantProperties.ClaudeVertex cfg = ai.claudeVertex();
            String effort = effort(cfg.effort(), "claude-vertex.effort");
            AnthropicClient client = AnthropicOkHttpClient.builder()
                    .backend(VertexBackend.builder()
                            .project(required(cfg.project(), "claude-vertex.project"))
                            .region(required(cfg.region(), "claude-vertex.region"))
                            .googleCredentials(credentials.get())
                            .build())
                    .timeout(timeout)
                    .maxRetries(0)
                    .build();
            providers.add(new ClaudeAdapter(CLAUDE_VERTEX, client, required(cfg.model(), "claude-vertex.model"), effort));
        }
        if (ai.geminiVertex() != null && ai.geminiVertex().enabled()) {
            AssistantProperties.GeminiVertex cfg = ai.geminiVertex();
            // Las mismas credenciales por defecto, con el mismo ámbito, que el SDK buscaría él solo; así llegan por aquí.
            Client client = Client.builder()
                    .vertexAI(true)
                    .project(required(cfg.project(), "gemini-vertex.project"))
                    .location(required(cfg.location(), "gemini-vertex.location"))
                    .credentials(credentials.get().createScoped(CLOUD_PLATFORM_SCOPE))
                    .build();
            providers.add(new GeminiAdapter(GEMINI_VERTEX, client, required(cfg.model(), "gemini-vertex.model"), timeout));
        }
        if (ai.claudeBedrock() != null && ai.claudeBedrock().enabled()) {
            providers.add(claudeBedrock(ai.claudeBedrock(), timeout, idTokens));
        }
        if (providers.isEmpty()) {
            throw new IllegalStateException("No hay ningún proveedor de IA activado");
        }
        return List.copyOf(providers);
    }

    /**
     * Claude Haiku 5.5 en Bedrock (Irlanda por defecto), por el endpoint bedrock-mantle de la región, firmado con SigV4 y
     * con las credenciales temporales de STS. Cada dato obligatorio falla al arrancar nombrando su propiedad: un plan B
     * a medias que no se descubre hasta el día de la caída no sirve de nada.
     */
    private static AiProvider claudeBedrock(AssistantProperties.ClaudeBedrock cfg, Duration timeout, GoogleIdTokens idTokens) {
        String regionId = required(cfg.region(), "claude-bedrock.region");
        if (!regionId.startsWith("eu-")) {
            throw new IllegalStateException(
                    "assistant.ai.claude-bedrock.region debe ser de la UE (eu-...): los datos de los clientes no salen de ella");
        }
        String model = required(cfg.model(), "claude-bedrock.model");
        if (!BEDROCK_MODEL.matcher(model).matches()) {
            throw new IllegalStateException("assistant.ai.claude-bedrock.model lleva el prefijo anthropic. (regional) o "
                    + "eu.anthropic. (perfil de la UE): un perfil us. o global. sacaría los datos de la UE");
        }
        String effort = effort(cfg.effort(), "claude-bedrock.effort");
        String roleArn = required(cfg.roleArn(), "claude-bedrock.role-arn");
        if (!ROLE_ARN.matcher(roleArn).matches()) {
            throw new IllegalStateException(
                    "assistant.ai.claude-bedrock.role-arn no es el ARN de un rol de IAM (arn:aws:iam::<cuenta>:role/<nombre>)");
        }
        String audience = required(cfg.audience(), "claude-bedrock.audience");
        euEndpoint(cfg.baseUrl(), BEDROCK_HOST, "claude-bedrock.base-url", "bedrock-mantle.eu-<región>.api.aws");
        euEndpoint(cfg.stsEndpoint(), STS_HOST, "claude-bedrock.sts-endpoint", "sts.eu-<región>.amazonaws.com");
        Region region = Region.of(regionId);
        BedrockMantleBackend.Builder backend = BedrockMantleBackend.builder()
                .region(region)
                .awsCredentialsProvider(StsWebIdentityCredentials.provider(
                        region, roleArn, audience, idTokens, optionalUri(cfg.stsEndpoint())));
        if (cfg.baseUrl() != null && !cfg.baseUrl().isBlank()) {
            backend.baseUrl(cfg.baseUrl());
        }
        AnthropicClient client = AnthropicOkHttpClient.builder()
                .backend(backend.build())
                .timeout(timeout)
                .maxRetries(0)
                .build();
        return new ClaudeAdapter(CLAUDE_BEDROCK, client, model, effort);
    }

    /**
     * El esfuerzo de un proveedor de Claude: vacío es «ninguno» (null para el adaptador, que entonces no manda
     * output_config), y otra cosa que no sea uno de los cinco niveles de Anthropic para al arrancar nombrando la
     * propiedad, como los demás datos de la IA.
     */
    static String effort(String value, String property) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String effort = value.strip();
        if (!EFFORTS.contains(effort)) {
            throw new IllegalStateException("assistant.ai." + property
                    + " tiene que ser low, medium, high, xhigh o max, o estar vacío para no pedir esfuerzo");
        }
        return effort;
    }

    /**
     * base-url y sts-endpoint, si no están vacíos, también son una variable de entorno (el enlace relajado de Spring
     * casa ASSISTANT_AI_CLAUDEBEDROCK_BASEURL): sin esta comprobación, un valor equivocado mandaría el texto de los
     * clientes o el token de identidad de Google fuera de la UE sin que el arranque se queje. Pide https y el host de
     * AWS de una región eu-; solo localhost y 127.0.0.1 (los servidores de los tests) se salen de la regla. El valor
     * no va en el mensaje: podría llevar credenciales.
     */
    private static void euEndpoint(String value, Pattern host, String property, String expectedHost) {
        if (value == null || value.isBlank()) {
            return;
        }
        String problem = "assistant.ai." + property + " tiene que ser https://" + expectedHost
                + ": los datos de los clientes no salen de la UE";
        URI uri;
        try {
            uri = URI.create(value.strip());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(problem);
        }
        String hostName = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (hostName.equals("localhost") || hostName.equals("127.0.0.1")) {
            return;
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null || !host.matcher(hostName).matches()) {
            throw new IllegalStateException(problem);
        }
    }

    private static URI optionalUri(String value) {
        return value == null || value.isBlank() ? null : URI.create(value);
    }

    private static GoogleCredentials applicationDefaultCredentials() {
        try {
            return GoogleCredentials.getApplicationDefault();
        } catch (IOException e) {
            throw new UncheckedIOException("No hay credenciales de Google por defecto", e);
        }
    }

    private static String required(String value, String property) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Falta assistant.ai." + property);
        }
        return value;
    }
}
