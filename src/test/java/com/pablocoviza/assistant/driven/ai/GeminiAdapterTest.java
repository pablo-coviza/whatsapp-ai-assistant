package com.pablocoviza.assistant.driven.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.genai.Client;
import com.google.genai.types.HttpOptions;
import com.pablocoviza.assistant.application.port.out.AiProviderException;
import com.pablocoviza.assistant.domain.model.AiRequest;
import com.pablocoviza.assistant.domain.model.AiResponse;
import com.pablocoviza.assistant.domain.model.AiStopReason;
import com.pablocoviza.assistant.domain.model.TokenUsage;
import com.pablocoviza.assistant.support.StubHttpServer;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * El SDK real contra un servidor local, en modo API key: el formato de
 * petición y respuesta de generateContent es el mismo que en Vertex AI.
 */
class GeminiAdapterTest {

    private static final AiRequest REQUEST = new AiRequest("Eres el asistente de Estudio Nora.", "¿Precio del facial?", 400);

    private final StubHttpServer server = new StubHttpServer();
    private final Client client = Client.builder()
            .apiKey("clave-de-prueba")
            .httpOptions(HttpOptions.builder().baseUrl(server.baseUrl()).build())
            .build();
    private final GeminiAdapter adapter = new GeminiAdapter("gemini-vertex", client, "gemini-modelo", Duration.ofSeconds(5));

    private static final String OK = """
            {"candidates":[{"content":{"role":"model","parts":[{"text":"La limpieza facial son 45 €."}]},"finishReason":"STOP"}],
             "modelVersion":"gemini-modelo-001",
             "usageMetadata":{"promptTokenCount":900,"cachedContentTokenCount":600,"candidatesTokenCount":20,"thoughtsTokenCount":40}}
            """;

    @AfterEach
    void tearDown() {
        server.close();
    }

    @Test
    void mandaElPromptYLeeTextoYTokens() {
        server.respond(200, """
                {"candidates":[{"content":{"role":"model","parts":[{"text":"La limpieza facial son 45 €."}]},"finishReason":"STOP"}],
                 "modelVersion":"gemini-modelo-001",
                 "usageMetadata":{"promptTokenCount":900,"cachedContentTokenCount":600,"candidatesTokenCount":20,"thoughtsTokenCount":40}}
                """);

        AiResponse response = adapter.generate(REQUEST);

        assertThat(response).isEqualTo(new AiResponse("La limpieza facial son 45 €.", "gemini-vertex",
                new TokenUsage(300, 600, 0, 20, 40), "gemini-modelo-001", AiStopReason.STOP));
        assertThat(adapter.model()).isEqualTo("gemini-modelo");
        assertThat(server.lastPath()).endsWith("/models/gemini-modelo:generateContent");
        assertThat(server.lastBody())
                .contains("Eres el asistente de Estudio Nora.")
                .contains("\"maxOutputTokens\":400");
    }

    /** El chat de la web le da a cada llamada lo que le queda de plazo: se espera eso, no los 5 s del adaptador. */
    @Test
    void conUnPlazoPorLlamadaNoEsperaMasQueEso() {
        server.respond(200, OK).delay(Duration.ofSeconds(2));

        long start = System.nanoTime();
        assertThatThrownBy(() -> adapter.generate(REQUEST, Duration.ofMillis(300))).isInstanceOf(AiProviderException.class)
                .extracting(e -> ((AiProviderException) e).kind()).isEqualTo(AiProviderException.Kind.TIMEOUT);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(1_500));
    }

    @Test
    void conUnPlazoPorLlamadaQueBastaContestaIgual() {
        server.respond(200, OK);

        AiResponse response = adapter.generate(REQUEST, Duration.ofSeconds(3));

        assertThat(response.text()).isEqualTo("La limpieza facial son 45 €.");
        assertThat(server.lastBody()).contains("\"maxOutputTokens\":400");
    }

    @Test
    void unaRespuestaBloqueadaSinTextoCuentaComoFallo() {
        server.respond(200, """
                {"promptFeedback":{"blockReason":"SAFETY"},"usageMetadata":{"promptTokenCount":900}}
                """);

        assertThatThrownBy(() -> adapter.generate(REQUEST)).isInstanceOf(AiProviderException.class)
                .extracting(e -> ((AiProviderException) e).kind()).isEqualTo(AiProviderException.Kind.VACIA);
    }

    @Test
    void unErrorHttpSeConvierteEnAiProviderException() {
        server.respond(503, "{\"error\":{\"code\":503,\"message\":\"Unavailable\",\"status\":\"UNAVAILABLE\"}}");

        assertThatThrownBy(() -> adapter.generate(REQUEST)).isInstanceOf(AiProviderException.class)
                .extracting(e -> ((AiProviderException) e).kind()).isEqualTo(AiProviderException.Kind.ERROR_SERVIDOR);
        // Sin reintentos del SDK: los decide la cadena.
        assertThat(server.requests()).isEqualTo(1);
    }
}
