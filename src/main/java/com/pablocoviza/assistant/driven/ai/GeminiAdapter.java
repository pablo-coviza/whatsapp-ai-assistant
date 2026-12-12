package com.pablocoviza.assistant.driven.ai;

import com.google.genai.Client;
import com.google.genai.errors.ApiException;
import com.google.genai.errors.GenAiIOException;
import com.google.genai.types.Content;
import com.google.genai.types.FinishReason;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.GenerateContentResponseUsageMetadata;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import com.google.genai.types.Part;
import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.port.out.AiProviderException;
import com.pablocoviza.assistant.domain.model.AiRequest;
import com.pablocoviza.assistant.domain.model.AiResponse;
import com.pablocoviza.assistant.domain.model.AiStopReason;
import com.pablocoviza.assistant.domain.model.TokenUsage;
import java.time.Duration;

/**
 * Gemini en Vertex AI. El cliente llega construido con proyecto y región.
 * Sin reintentos del SDK: los reintentos y el salto al siguiente modelo los
 * decide la cadena; si el SDK reintenta por su cuenta, una caída tarda
 * segundos de más en llegar al siguiente modelo.
 */
public class GeminiAdapter implements AiProvider {

    private final String name;
    private final Client client;
    private final String model;
    private final int timeoutMillis;

    public GeminiAdapter(String name, Client client, String model, Duration timeout) {
        this.name = name;
        this.client = client;
        this.model = model;
        this.timeoutMillis = Math.toIntExact(timeout.toMillis());
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public AiResponse generate(AiRequest request) {
        return generate(request, timeoutMillis);
    }

    /** timeout: lo que se espera esta llamada, en lugar del plazo del adaptador. */
    @Override
    public AiResponse generate(AiRequest request, Duration timeout) {
        return generate(request, Math.toIntExact(timeout.toMillis()));
    }

    private AiResponse generate(AiRequest request, int timeoutMillis) {
        GenerateContentConfig config = GenerateContentConfig.builder()
                .systemInstruction(Content.fromParts(Part.fromText(request.instructions())))
                .maxOutputTokens(request.maxOutputTokens())
                .httpOptions(HttpOptions.builder()
                        .timeout(timeoutMillis)
                        .retryOptions(HttpRetryOptions.builder().attempts(1).build())
                        .build())
                .build();
        GenerateContentResponse response;
        try {
            response = client.models.generateContent(model, request.customerMessage(), config);
        } catch (ApiException e) {
            throw new AiProviderException(AiProviderException.kindOfStatus(e.code()), name + ": error HTTP " + e.code(), e);
        } catch (GenAiIOException e) {
            throw new AiProviderException(AiProviderException.Kind.TIMEOUT, name + ": sin respuesta a tiempo", e);
        } catch (RuntimeException e) {
            throw new AiProviderException(AiProviderException.Kind.ERROR, name + ": error en la llamada", e);
        }
        String text = response.text() == null ? "" : response.text().strip();
        AiStopReason stopReason = response.finishReason() == null ? null : stopReasonOf(response.finishReason());
        if (text.isEmpty()) {
            throw new AiProviderException(stopReason == AiStopReason.SAFETY ? AiProviderException.Kind.RECHAZO
                    : AiProviderException.Kind.VACIA, name + ": respuesta vacía o bloqueada");
        }
        String servedModel = response.modelVersion().orElse(null);
        // promptTokenCount incluye la parte leída de caché; el razonamiento va aparte y se cobra como salida.
        GenerateContentResponseUsageMetadata usage = response.usageMetadata().orElse(null);
        if (usage == null) {
            return new AiResponse(text, name, TokenUsage.of(0, 0), servedModel, stopReason);
        }
        long cached = usage.cachedContentTokenCount().orElse(0);
        long prompt = usage.promptTokenCount().orElse(0);
        return new AiResponse(text, name, new TokenUsage(
                Math.max(0, prompt - cached),
                cached,
                0,
                usage.candidatesTokenCount().orElse(0),
                usage.thoughtsTokenCount().orElse(0)),
                servedModel, stopReason);
    }

    private static AiStopReason stopReasonOf(FinishReason reason) {
        return switch (reason.toString()) {
            case "STOP" -> AiStopReason.STOP;
            case "MAX_TOKENS" -> AiStopReason.MAX_TOKENS;
            case "SAFETY", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII" -> AiStopReason.SAFETY;
            default -> AiStopReason.OTRO;
        };
    }
}
