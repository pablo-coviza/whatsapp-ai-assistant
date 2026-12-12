package com.pablocoviza.assistant.driven.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.pablocoviza.assistant.application.port.out.AiProviderException;
import com.pablocoviza.assistant.domain.model.AiRequest;
import com.pablocoviza.assistant.domain.model.AiResponse;
import com.pablocoviza.assistant.domain.model.AiStopReason;
import com.pablocoviza.assistant.domain.model.TokenUsage;
import com.pablocoviza.assistant.support.StubHttpServer;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** El SDK real habla HTTP con un servidor local: se prueba la petición y la lectura de la respuesta. */
class ClaudeAdapterTest {

    private static final AiRequest REQUEST = new AiRequest("Eres el asistente de Estudio Nora.", "¿Precio del facial?", 400);

    private final StubHttpServer server = new StubHttpServer();
    private final AnthropicClient client = AnthropicOkHttpClient.builder()
            .apiKey("clave-de-prueba")
            .baseUrl(server.baseUrl())
            .timeout(Duration.ofSeconds(5))
            .maxRetries(0)
            .build();
    private final ClaudeAdapter adapter = new ClaudeAdapter("claude-vertex", client, "claude-haiku-5-5", "low");

    @AfterEach
    void tearDown() {
        server.close();
    }

    @Test
    void mandaElPromptYLeeTextoYTokens() {
        server.respond(200, message("end_turn", "La limpieza facial son 45 €."));

        AiResponse response = adapter.generate(REQUEST);

        assertThat(response).isEqualTo(new AiResponse("La limpieza facial son 45 €.", "claude-vertex",
                new TokenUsage(1200, 3000, 500, 25, 0), "claude-haiku-5-5", AiStopReason.END_TURN));
        assertThat(adapter.model()).isEqualTo("claude-haiku-5-5");
        assertThat(adapter.effort()).isEqualTo("low");
        assertThat(adapter.reasoning()).isEqualTo("desactivado");
        assertThat(server.lastPath()).isEqualTo("/v1/messages");
        assertThat(server.lastBody())
                .contains("\"model\":\"claude-haiku-5-5\"")
                .contains("\"max_tokens\":400")
                .contains("\"type\":\"disabled\"")
                .contains("\"effort\":\"low\"")
                .contains("Eres el asistente de Estudio Nora.");
    }

    /** El chat de la web le da a cada llamada lo que le queda de plazo: se espera eso, no los 5 s del cliente. */
    @Test
    void conUnPlazoPorLlamadaNoEsperaMasQueEso() {
        server.respond(200, message("end_turn", "La limpieza facial son 45 €.")).delay(Duration.ofSeconds(2));

        long start = System.nanoTime();
        assertThatThrownBy(() -> adapter.generate(REQUEST, Duration.ofMillis(300))).isInstanceOf(AiProviderException.class)
                .extracting(e -> ((AiProviderException) e).kind()).isEqualTo(AiProviderException.Kind.TIMEOUT);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(1_500));
    }

    @Test
    void conUnPlazoPorLlamadaQueBastaContestaIgual() {
        server.respond(200, message("end_turn", "La limpieza facial son 45 €."));

        AiResponse response = adapter.generate(REQUEST, Duration.ofSeconds(3));

        assertThat(response.text()).isEqualTo("La limpieza facial son 45 €.");
        assertThat(server.lastBody()).contains("\"max_tokens\":400").contains("\"effort\":\"low\"");
    }

    @Test
    void unRechazoDelModeloCuentaComoFallo() {
        server.respond(200, message("refusal", ""));

        assertThatThrownBy(() -> adapter.generate(REQUEST)).isInstanceOf(AiProviderException.class)
                .extracting(e -> ((AiProviderException) e).kind()).isEqualTo(AiProviderException.Kind.RECHAZO);
    }

    @Test
    void unaRespuestaVaciaCuentaComoFallo() {
        server.respond(200, message("end_turn", "  "));

        assertThatThrownBy(() -> adapter.generate(REQUEST)).isInstanceOf(AiProviderException.class);
    }

    @Test
    void unErrorHttpSeConvierteEnAiProviderException() {
        server.respond(529, "{\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\",\"message\":\"Overloaded\"}}");

        assertThatThrownBy(() -> adapter.generate(REQUEST)).isInstanceOf(AiProviderException.class)
                .extracting(e -> ((AiProviderException) e).kind()).isEqualTo(AiProviderException.Kind.ERROR_SERVIDOR);
        // Sin reintentos del SDK: los decide la cadena.
        assertThat(server.requests()).isEqualTo(1);
    }

    @Test
    void unLimiteDeRitmoSeClasificaComoLimite() {
        server.respond(429, "{\"type\":\"error\",\"error\":{\"type\":\"rate_limit_error\",\"message\":\"Too many\"}}");

        assertThatThrownBy(() -> adapter.generate(REQUEST))
                .extracting(e -> ((AiProviderException) e).kind()).isEqualTo(AiProviderException.Kind.LIMITE);
    }

    private static String message(String stopReason, String text) {
        return """
                {"id":"msg_01","type":"message","role":"assistant","model":"claude-haiku-5-5",
                 "content":[{"type":"text","text":"%s"}],
                 "stop_reason":"%s","stop_sequence":null,
                 "usage":{"input_tokens":1200,"cache_read_input_tokens":3000,"cache_creation_input_tokens":500,"output_tokens":25}}
                """.formatted(text, stopReason);
    }
}
