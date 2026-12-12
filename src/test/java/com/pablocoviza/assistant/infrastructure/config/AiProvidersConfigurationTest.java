package com.pablocoviza.assistant.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.port.out.GoogleIdTokens;
import com.pablocoviza.assistant.domain.model.AiRequest;
import com.pablocoviza.assistant.domain.model.AiResponse;
import com.pablocoviza.assistant.support.FakeGoogleIdTokens;
import com.pablocoviza.assistant.support.StubHttpServer;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/**
 * Los proveedores que monta la configuración según lo activado: el orden de la cadena, los datos que exige cada uno
 * (con la propiedad por su nombre) y, con Bedrock, el recorrido entero contra servidores locales de STS y Bedrock.
 */
class AiProvidersConfigurationTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final AiRequest REQUEST = new AiRequest("Eres el asistente de Estudio Nora.", "¿Precio del facial?", 400);
    private static final String ROLE_ARN = "arn:aws:iam::123456789012:role/wa-entrada-bedrock";
    /** Credenciales de Google falsas, para Vertex: el SDK no llama a nadie hasta la primera petición. */
    private static final GoogleCredentials GOOGLE = GoogleCredentials.create(new AccessToken("prueba", null));

    private final StubHttpServer sts = new StubHttpServer();
    private final StubHttpServer bedrock = new StubHttpServer();
    private final FakeGoogleIdTokens idTokens = new FakeGoogleIdTokens();

    @AfterEach
    void tearDown() {
        sts.close();
        bedrock.close();
    }

    @Test
    void sinNingunProveedorActivadoNoArranca() {
        AssistantProperties.Ai ai = new AssistantProperties.Ai(vertexClaude(false), vertexGemini(false), bedrock(false));

        assertThatThrownBy(() -> providers(ai)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No hay ningún proveedor de IA activado");
    }

    @Test
    void sinBloquesDeConfiguracionTampocoArranca() {
        assertThatThrownBy(() -> providers(new AssistantProperties.Ai(null, null, null)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("No hay ningún proveedor");
    }

    @Test
    void conTodoEncendidoMontaClaudeGeminiYBedrockEnEseOrden() {
        AssistantProperties.Ai ai = new AssistantProperties.Ai(vertexClaude(true), vertexGemini(true), bedrock(true));

        List<AiProvider> providers = providers(ai);

        assertThat(providers).extracting(AiProvider::name)
                .containsExactly(AiProvidersConfiguration.CLAUDE_VERTEX, AiProvidersConfiguration.GEMINI_VERTEX,
                        AiProvidersConfiguration.CLAUDE_BEDROCK)
                .containsExactly("claude-vertex", "gemini-vertex", "claude-bedrock");
        assertThat(providers).extracting(AiProvider::model)
                .containsExactly("claude-haiku-5-5", "gemini-3.1-flash-lite", "anthropic.claude-haiku-4-5");
        // Montarlos no llama a nadie: ni a STS, ni a Google por un token.
        assertThat(sts.requests()).isZero();
        assertThat(idTokens.audiences()).isEmpty();
    }

    @Test
    void conSoloBedrockNoSePidenLasCredencialesDeGoogleDeVertex() {
        AssistantProperties.Ai ai = new AssistantProperties.Ai(vertexClaude(false), vertexGemini(false), bedrock(true));

        List<AiProvider> providers = AiProvidersConfiguration.providers(ai, TIMEOUT, () -> {
            throw new AssertionError("Con Vertex apagado no se piden las credenciales de Google");
        }, idTokens);

        assertThat(providers).extracting(AiProvider::name).containsExactly("claude-bedrock");
    }

    @Test
    void bedrockApagadoPorDefectoNoSeMonta() {
        AssistantProperties.Ai ai = new AssistantProperties.Ai(vertexClaude(true), vertexGemini(false), bedrock(false));

        assertThat(providers(ai)).extracting(AiProvider::name).containsExactly("claude-vertex");
    }

    @Test
    void bedrockEncendidoSinSusDatosNoArrancaYDiceCualFalta() {
        assertMissing(cfg -> withModel(cfg, null), "assistant.ai.claude-bedrock.model");
        assertMissing(cfg -> withModel(cfg, "  "), "assistant.ai.claude-bedrock.model");
        assertMissing(cfg -> new AssistantProperties.ClaudeBedrock(true, cfg.region(), cfg.model(), cfg.effort(), "", cfg.audience(),
                cfg.stsEndpoint(), cfg.baseUrl()), "assistant.ai.claude-bedrock.role-arn");
        assertMissing(cfg -> new AssistantProperties.ClaudeBedrock(true, cfg.region(), cfg.model(), cfg.effort(), null, cfg.audience(),
                cfg.stsEndpoint(), cfg.baseUrl()), "assistant.ai.claude-bedrock.role-arn");
        assertMissing(cfg -> new AssistantProperties.ClaudeBedrock(true, cfg.region(), cfg.model(), cfg.effort(), cfg.roleArn(), "",
                cfg.stsEndpoint(), cfg.baseUrl()), "assistant.ai.claude-bedrock.audience");
        assertMissing(cfg -> new AssistantProperties.ClaudeBedrock(true, "", cfg.model(), cfg.effort(), cfg.roleArn(), cfg.audience(),
                cfg.stsEndpoint(), cfg.baseUrl()), "assistant.ai.claude-bedrock.region");
    }

    @Test
    void elRolTieneQueSerUnArnDeIam() {
        // Lo que pasa si se deja el marcador del README sin cambiar, o se pega otra cosa.
        for (String roleArn : List.of("<la cuenta de AWS>", "wa-entrada-bedrock", "arn:aws:iam::123:role/x",
                "arn:aws:iam::123456789012:user/pablo")) {
            AssistantProperties.Ai ai = new AssistantProperties.Ai(vertexClaude(false), vertexGemini(false),
                    new AssistantProperties.ClaudeBedrock(true, "eu-west-1", "anthropic.claude-haiku-4-5", "", roleArn,
                            "wa-entrada-bedrock", "", ""));

            assertThatThrownBy(() -> providers(ai)).as(roleArn).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("assistant.ai.claude-bedrock.role-arn");
        }
    }

    @Test
    void elEsfuerzoTieneQueSerUnNivelDeAnthropicOVacio() {
        // Vacío: ninguno (Haiku 4.5 no admite effort). Un nivel de Anthropic: se manda. Otra cosa: no arranca.
        assertThat(AiProvidersConfiguration.effort("", "claude-bedrock.effort")).isNull();
        assertThat(AiProvidersConfiguration.effort(null, "claude-bedrock.effort")).isNull();
        assertThat(AiProvidersConfiguration.effort(" low ", "claude-vertex.effort")).isEqualTo("low");
        for (String effort : List.of("bajo", "LOW", "none", "0")) {
            AssistantProperties.Ai ai = new AssistantProperties.Ai(vertexClaude(false), vertexGemini(false),
                    new AssistantProperties.ClaudeBedrock(true, "eu-west-1", "eu.anthropic.claude-haiku-4-5", effort,
                            ROLE_ARN, "wa-entrada-bedrock", "", ""));

            assertThatThrownBy(() -> providers(ai)).as(effort).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("assistant.ai.claude-bedrock.effort");
        }
    }

    @Test
    void elEsfuerzoDeVertexTambienSeValidaAntesDeConstruirNada() {
        AssistantProperties.Ai ai = new AssistantProperties.Ai(
                new AssistantProperties.ClaudeVertex(true, "acme-wa-test", "eu", "claude-haiku-5-5", "alto"),
                vertexGemini(false), bedrock(false));

        assertThatThrownBy(() -> providers(ai)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("assistant.ai.claude-vertex.effort");
    }

    @Test
    void elModeloDeBedrockEsElRegionalOSuPerfilDeLaUe() {
        // Lo mismo que valida claude_bedrock_model en Terraform, por si una variable de entorno se saltara el plan.
        for (String modelo : List.of("us.anthropic.claude-haiku-4-5", "global.anthropic.claude-haiku-4-5", "claude-haiku-4-5",
                "anthropic.claude-haiku-4-5/extra")) {
            assertThatThrownBy(() -> providers(new AssistantProperties.Ai(vertexClaude(false), vertexGemini(false),
                    withModel(bedrock(true), modelo)))).as(modelo).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("assistant.ai.claude-bedrock.model");
        }
        for (String modelo : List.of("anthropic.claude-haiku-4-5", "eu.anthropic.claude-haiku-4-5",
                "anthropic.claude-haiku-4-5-20251001-v1:0")) {
            assertThat(providers(new AssistantProperties.Ai(vertexClaude(false), vertexGemini(false),
                    withModel(bedrock(true), modelo)))).extracting(AiProvider::model).containsExactly(modelo);
        }
    }

    @Test
    void bedrockSoloEnLaUe() {
        AssistantProperties.Ai ai = new AssistantProperties.Ai(vertexClaude(false), vertexGemini(false),
                new AssistantProperties.ClaudeBedrock(true, "us-east-1", "anthropic.claude-haiku-4-5", "", ROLE_ARN,
                        "wa-entrada-bedrock", "", ""));

        assertThatThrownBy(() -> providers(ai)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("assistant.ai.claude-bedrock.region")
                .hasMessageContaining("UE");
    }

    // base-url y sts-endpoint no tienen variable propia en application.yml, pero Spring los casa con
    // ASSISTANT_AI_CLAUDEBEDROCK_BASEURL y ..._STSENDPOINT: si no están vacíos, solo se admiten los de AWS en la UE.

    @Test
    void bedrockAdmiteLosEndpointsDeAwsDeUnaRegionDeLaUeYLosServidoresLocalesDeLosTests() {
        for (String[] urls : new String[][] {
                {"https://bedrock-mantle.eu-west-1.api.aws/anthropic", "https://sts.eu-west-1.amazonaws.com"},
                {"https://bedrock-mantle.eu-central-1.api.aws", "https://sts.eu-central-1.amazonaws.com/"},
                {"https://BEDROCK-MANTLE.eu-south-2.api.aws:443/anthropic", "https://sts.eu-north-1.amazonaws.com"}, // gitleaks:allow (un host, no una clave)
                {"http://localhost:8080/anthropic", "http://localhost:8081"},
                {"http://127.0.0.1:8080", "http://127.0.0.1:8081"}}) {
            AssistantProperties.Ai ai = bedrockEndpoints(urls[0], urls[1]);

            assertThat(providers(ai)).as(urls[0] + " " + urls[1]).extracting(AiProvider::name).containsExactly("claude-bedrock");
        }
    }

    @Test
    void bedrockNoAdmiteUnBaseUrlQueNoSeaDeAwsEnLaUe() {
        for (String baseUrl : List.of(
                "https://evil.example/anthropic",
                "http://bedrock-mantle.eu-west-1.api.aws/anthropic",
                "https://bedrock-mantle.us-east-1.api.aws/anthropic",
                "https://bedrock-mantle.eu-west-1.api.aws.evil.example/anthropic",
                "https://evil-bedrock-mantle.eu-west-1.api.aws",
                "https://bedrock-mantle.eu-west-1.api.aws@evil.example/anthropic",
                "https://bedrock-mantle.eu-west-1.api.aws:secreto@evil.example/",
                "https://evil.example/#@bedrock-mantle.eu-west-1.api.aws",
                "https://evil.example/?x=bedrock-mantle.eu-west-1.api.aws",
                "https://localhost.evil.example",
                "https://sts.eu-west-1.amazonaws.com",
                "ftp://bedrock-mantle.eu-west-1.api.aws",
                "bedrock-mantle.eu-west-1.api.aws",
                "no es una url")) {
            assertThatThrownBy(() -> providers(bedrockEndpoints(baseUrl, ""))).as(baseUrl)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("assistant.ai.claude-bedrock.base-url")
                    .hasMessageContaining("bedrock-mantle.eu-<región>.api.aws")
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("secreto").doesNotContain("evil"));
        }
    }

    @Test
    void bedrockNoAdmiteUnStsEndpointQueNoSeaDeAwsEnLaUe() {
        for (String stsEndpoint : List.of(
                "https://evil.example",
                "http://sts.eu-west-1.amazonaws.com",
                "https://sts.amazonaws.com",
                "https://sts.us-east-1.amazonaws.com",
                "https://sts.eu-west-1.amazonaws.com.evil.example",
                "https://sts.eu-west-1.amazonaws.com@evil.example",
                "https://evil.example/#@sts.eu-west-1.amazonaws.com",
                "https://bedrock-mantle.eu-west-1.api.aws",
                "no es una url")) {
            assertThatThrownBy(() -> providers(bedrockEndpoints("", stsEndpoint))).as(stsEndpoint)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("assistant.ai.claude-bedrock.sts-endpoint")
                    .hasMessageContaining("sts.eu-<región>.amazonaws.com");
        }
    }

    /** El camino del fallo: la variable de entorno, con el enlace relajado de Spring, llega a la configuración. */
    @Test
    void unaVariableDeEntornoQueDesvieBedrockFueraDeLaUeHaceQueLaAplicacionNoArranque() throws IOException {
        for (Map<String, Object> variables : List.of(
                Map.<String, Object>of("ASSISTANT_AI_CLAUDEBEDROCK_BASEURL", "https://bedrock.example.com/anthropic"),
                Map.<String, Object>of("ASSISTANT_AI_CLAUDEBEDROCK_STSENDPOINT", "https://sts.us-east-1.amazonaws.com"))) {
            StandardEnvironment env = EuEndpointsTest.defaults();
            env.getPropertySources().addFirst(new MapPropertySource("terraform", Map.of(
                    "assistant.ai.claude-vertex.enabled", "false",
                    "assistant.ai.gemini-vertex.enabled", "false",
                    "assistant.ai.claude-bedrock.enabled", "true",
                    "assistant.ai.claude-bedrock.role-arn", ROLE_ARN,
                    "assistant.ai.claude-bedrock.audience", "wa-entrada-bedrock")));
            env.getPropertySources().addFirst(new SystemEnvironmentPropertySource("systemEnvironment", variables));
            AssistantProperties properties = Binder.get(env).bind("assistant", AssistantProperties.class).get();

            assertThat(properties.ai().claudeBedrock().baseUrl() + properties.ai().claudeBedrock().stsEndpoint())
                    .as("la variable sí llega a la configuración").isNotEmpty();
            assertThatThrownBy(() -> providers(properties.ai())).as(variables.toString())
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("los datos de los clientes no salen de la UE");
        }
    }

    /** Con los valores de la configuración, la petición pasa por STS y por Bedrock, y se cuenta como claude-bedrock. */
    @Test
    void bedrockContestaConLasCredencialesDelRolConfigurado() {
        sts.respond(200, stsResponse(), Map.of("Content-Type", "text/xml"));
        bedrock.respond(200, """
                {"id":"msg_01","type":"message","role":"assistant","model":"anthropic.claude-haiku-4-5",
                 "content":[{"type":"text","text":"La limpieza facial son 45 €."}],
                 "stop_reason":"end_turn","stop_sequence":null,
                 "usage":{"input_tokens":1200,"cache_read_input_tokens":0,"cache_creation_input_tokens":0,"output_tokens":25}}
                """);
        AssistantProperties.Ai ai = new AssistantProperties.Ai(vertexClaude(false), vertexGemini(false),
                new AssistantProperties.ClaudeBedrock(true, "eu-west-1", "anthropic.claude-haiku-4-5", "", ROLE_ARN,
                        "wa-entrada-bedrock", sts.baseUrl(), bedrock.baseUrl() + "/anthropic"));

        AiResponse response = providers(ai).get(0).generate(REQUEST);

        assertThat(response.provider()).isEqualTo("claude-bedrock");
        assertThat(response.text()).isEqualTo("La limpieza facial son 45 €.");
        assertThat(sts.lastBody()).contains("Action=AssumeRoleWithWebIdentity")
                .contains("RoleArn=arn%3Aaws%3Aiam%3A%3A123456789012%3Arole%2Fwa-entrada-bedrock");
        assertThat(idTokens.audiences()).containsExactly("wa-entrada-bedrock");
        assertThat(bedrock.lastPath()).isEqualTo("/anthropic/v1/messages");
        assertThat(bedrock.lastHeader("Authorization")).contains("/eu-west-1/bedrock-mantle/aws4_request");
        assertThat(bedrock.lastBody()).contains("\"model\":\"anthropic.claude-haiku-4-5\"").doesNotContain("output_config");
    }

    /**
     * Spring, con la configuración de verdad: los valores por defecto de application.yml, más el rol y la audiencia que
     * pone Terraform, llegan a los proveedores. Es lo único que prueba el cableado de los beans (el perfil !test no se
     * carga en los demás tests) y que los nombres de las propiedades del YAML son los del código.
     */
    @Test
    void springMontaBedrockConLosValoresDeApplicationYml() throws IOException {
        StandardEnvironment env = EuEndpointsTest.defaults();
        env.getPropertySources().addFirst(new MapPropertySource("terraform", Map.of(
                "assistant.ai.claude-vertex.enabled", "false",
                "assistant.ai.gemini-vertex.enabled", "false",
                "assistant.ai.claude-bedrock.enabled", "true",
                "assistant.ai.claude-bedrock.role-arn", ROLE_ARN,
                "assistant.ai.claude-bedrock.audience", "wa-entrada-bedrock")));
        AssistantProperties properties = Binder.get(env).bind("assistant", AssistantProperties.class).get();

        new ApplicationContextRunner()
                .withUserConfiguration(AiProvidersConfiguration.class)
                .withBean(AssistantProperties.class, () -> properties)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(GoogleIdTokens.class);
                    @SuppressWarnings("unchecked")
                    List<AiProvider> providers = context.getBean("aiProviders", List.class);
                    assertThat(providers).extracting(AiProvider::name).containsExactly("claude-bedrock");
                    assertThat(providers).extracting(AiProvider::model).containsExactly("anthropic.claude-haiku-4-5");
                    // Haiku 4.5 no admite effort: application.yml lo deja vacío y el adaptador no manda output_config.
                    assertThat(providers).extracting(AiProvider::effort).containsExactly((String) null);
                });
    }

    private void assertMissing(Function<AssistantProperties.ClaudeBedrock, AssistantProperties.ClaudeBedrock> broken,
            String property) {
        AssistantProperties.Ai ai = new AssistantProperties.Ai(vertexClaude(false), vertexGemini(false), broken.apply(bedrock(true)));

        assertThatThrownBy(() -> providers(ai)).as(property).isInstanceOf(IllegalStateException.class)
                .hasMessage("Falta " + property);
    }

    private List<AiProvider> providers(AssistantProperties.Ai ai) {
        return AiProvidersConfiguration.providers(ai, TIMEOUT, () -> GOOGLE, idTokens);
    }

    private static AssistantProperties.ClaudeBedrock withModel(AssistantProperties.ClaudeBedrock cfg, String model) {
        return new AssistantProperties.ClaudeBedrock(cfg.enabled(), cfg.region(), model, cfg.effort(), cfg.roleArn(),
                cfg.audience(), cfg.stsEndpoint(), cfg.baseUrl());
    }

    private static AssistantProperties.ClaudeVertex vertexClaude(boolean enabled) {
        return new AssistantProperties.ClaudeVertex(enabled, "acme-wa-test", "eu", "claude-haiku-5-5", "low");
    }

    private static AssistantProperties.GeminiVertex vertexGemini(boolean enabled) {
        return new AssistantProperties.GeminiVertex(enabled, "acme-wa-test", "eu", "gemini-3.1-flash-lite");
    }

    /** Como en application.yml, con role-arn y audience puestos (los que da Terraform) y sin los dos de los tests. */
    private static AssistantProperties.ClaudeBedrock bedrock(boolean enabled) {
        return new AssistantProperties.ClaudeBedrock(enabled, "eu-west-1", "anthropic.claude-haiku-4-5", "", ROLE_ARN,
                "wa-entrada-bedrock", "", "");
    }

    private static AssistantProperties.Ai bedrockEndpoints(String baseUrl, String stsEndpoint) {
        return new AssistantProperties.Ai(vertexClaude(false), vertexGemini(false),
                new AssistantProperties.ClaudeBedrock(true, "eu-west-1", "anthropic.claude-haiku-4-5", "", ROLE_ARN,
                        "wa-entrada-bedrock", stsEndpoint, baseUrl));
    }

    private static String stsResponse() {
        return """
                <AssumeRoleWithWebIdentityResponse xmlns="https://sts.amazonaws.com/doc/2011-06-15/">
                  <AssumeRoleWithWebIdentityResult>
                    <Credentials>
                      <AccessKeyId>ASIAFAKEACCESSKEY0001</AccessKeyId>
                      <SecretAccessKey>clave-secreta-de-prueba-0000000000000000000</SecretAccessKey>
                      <SessionToken>token-de-sesion-de-prueba</SessionToken>
                      <Expiration>%s</Expiration>
                    </Credentials>
                  </AssumeRoleWithWebIdentityResult>
                  <ResponseMetadata><RequestId>0000-fake</RequestId></ResponseMetadata>
                </AssumeRoleWithWebIdentityResponse>
                """.formatted(Instant.now().plus(Duration.ofHours(1)));
    }
}
