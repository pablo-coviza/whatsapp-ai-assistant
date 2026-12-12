package com.pablocoviza.assistant.driven.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.vertex.backends.VertexBackend;
import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.pablocoviza.assistant.application.port.out.AiProviderException;
import com.pablocoviza.assistant.application.service.AiProviderChain;
import com.pablocoviza.assistant.application.service.ChainOutcome;
import com.pablocoviza.assistant.application.settings.ChainSettings;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.AttemptResult;
import com.pablocoviza.assistant.domain.model.AiRequest;
import com.pablocoviza.assistant.domain.model.AiResponse;
import com.pablocoviza.assistant.support.FakeAiProvider;
import com.pablocoviza.assistant.support.FakeTelemetry;
import com.pablocoviza.assistant.support.MutableClock;
import com.pablocoviza.assistant.support.StubHttpServer;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Con la cuota de Claude en Vertex a 0 (visto el 18/10/2026 en la multirregión eu; desde el 6/11/2026 Claude va a
 * europe-west1, con su cuota regional), Vertex contesta 429 con su formato de error,
 * no con el de Anthropic. El SDK real, con el backend de Vertex contra un servidor local, lo clasifica como
 * límite, y la cadena, con los valores de application.yml, contesta con el siguiente proveedor (Gemini).
 */
class ClaudeVertexQuotaTest {

    private static final AiRequest REQUEST = new AiRequest("Eres el asistente de Barbería Prueba.", "¿Cuánto cuesta un corte?", 400);
    private static final String VERTEX_429 = """
            {"error":{"code":429,"message":"Quota exceeded for aiplatform.googleapis.com/online_prediction_requests_per_base_model with base model: anthropic-claude-haiku.","status":"RESOURCE_EXHAUSTED"}}""";
    // Los de assistant.chain en application.yml.
    private static final ChainSettings SETTINGS = new ChainSettings(1, 3, Duration.ofMinutes(5));

    private final StubHttpServer vertex = new StubHttpServer().respond(429, VERTEX_429);
    private final AnthropicClient client = AnthropicOkHttpClient.builder()
            .backend(VertexBackend.builder()
                    .project("acme-wa-stg")
                    .region("europe-west1")
                    .baseUrl(vertex.baseUrl())
                    .googleCredentials(GoogleCredentials.create(new AccessToken("prueba", null)))
                    .build())
            .timeout(Duration.ofSeconds(5))
            .maxRetries(0)
            .build();
    private final ClaudeAdapter claude = new ClaudeAdapter("claude-vertex", client, "claude-haiku-5-5", "low");
    private final FakeTelemetry telemetry = new FakeTelemetry();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-10-20T10:00:00Z"), ZoneId.of("Europe/Madrid"));

    @AfterEach
    void tearDown() {
        vertex.close();
    }

    @Test
    void elLimiteDeCuotaDeVertexSeClasificaComoLimite() {
        assertThatThrownBy(() -> claude.generate(REQUEST)).isInstanceOf(AiProviderException.class)
                .extracting(e -> ((AiProviderException) e).kind()).isEqualTo(AiProviderException.Kind.LIMITE);
        assertThat(vertex.lastPath())
                .isEqualTo("/v1/projects/acme-wa-stg/locations/europe-west1/publishers/anthropic/models/claude-haiku-5-5:rawPredict");
        assertThat(vertex.requests()).isEqualTo(1);
    }

    @Test
    void conClaudeSinCuotaContestaGemini() {
        FakeAiProvider gemini = new FakeAiProvider("gemini-vertex");

        ChainOutcome outcome = new AiProviderChain(List.of(claude, gemini), SETTINGS, clock, telemetry).generate(REQUEST);

        assertThat(outcome.response()).map(AiResponse::provider).contains("gemini-vertex");
        assertThat(outcome.attempts())
                .extracting(ChainOutcome.Attempt::provider, ChainOutcome.Attempt::attempt, ChainOutcome.Attempt::result)
                .containsExactly(
                        tuple("claude-vertex", 1, AttemptResult.LIMITE),
                        tuple("claude-vertex", 2, AttemptResult.LIMITE),
                        tuple("gemini-vertex", 1, AttemptResult.OK));
        assertThat(vertex.requests()).isEqualTo(2);
    }

    @Test
    void trasTresLimitesDejaDeLlamarAClaudeCincoMinutos() {
        FakeAiProvider gemini = new FakeAiProvider("gemini-vertex");
        AiProviderChain chain = new AiProviderChain(List.of(claude, gemini), SETTINGS, clock, telemetry);

        chain.generate(REQUEST);
        chain.generate(REQUEST);
        ChainOutcome third = chain.generate(REQUEST);

        assertThat(third.response()).map(AiResponse::provider).contains("gemini-vertex");
        assertThat(third.attempts()).extracting(ChainOutcome.Attempt::result)
                .containsExactly(AttemptResult.CIRCUITO_ABIERTO, AttemptResult.OK);
        assertThat(vertex.requests()).isEqualTo(3);
        assertThat(gemini.calls()).isEqualTo(3);
    }
}
