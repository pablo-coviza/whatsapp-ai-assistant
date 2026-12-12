package com.pablocoviza.assistant.driven.ai;

import com.anthropic.client.AnthropicClient;
import com.anthropic.core.RequestOptions;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.messages.ContentBlock;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.ThinkingConfigDisabled;
import com.anthropic.models.messages.Usage;
import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.port.out.AiProviderException;
import com.pablocoviza.assistant.domain.model.AiRequest;
import com.pablocoviza.assistant.domain.model.AiResponse;
import com.pablocoviza.assistant.domain.model.AiStopReason;
import com.pablocoviza.assistant.domain.model.TokenUsage;
import java.time.Duration;
import java.util.stream.Collectors;

/**
 * Claude por cualquier backend del SDK (Vertex AI o Bedrock): el cliente llega
 * ya construido. Sin razonamiento y, si el modelo lo admite, con esfuerzo bajo:
 * para preguntas de precios y citas no aporta y encarece y alarga la respuesta.
 * Con effort nulo no se manda output_config: Haiku 4.5 no admite effort (no está
 * entre los modelos de la página «Effort» de Anthropic, 1/11/2026) y la llamada
 * fallaría.
 */
public class ClaudeAdapter implements AiProvider {

    private final String name;
    private final AnthropicClient client;
    private final String model;
    private final String effort;

    /** effort: low, medium, high, xhigh o max, o null para no pedir ninguno. */
    public ClaudeAdapter(String name, AnthropicClient client, String model, String effort) {
        this.name = name;
        this.client = client;
        this.model = model;
        this.effort = effort;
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
    public String effort() {
        return effort;
    }

    @Override
    public String reasoning() {
        return "desactivado";
    }

    @Override
    public AiResponse generate(AiRequest request) {
        return generate(request, null);
    }

    /** timeout: lo que se espera esta llamada; null, el plazo con el que se construyó el cliente. */
    @Override
    public AiResponse generate(AiRequest request, Duration timeout) {
        MessageCreateParams.Builder params = MessageCreateParams.builder()
                .model(model)
                .maxTokens(request.maxOutputTokens())
                .thinking(ThinkingConfigDisabled.builder().build())
                .system(request.instructions())
                .addUserMessage(request.customerMessage());
        if (effort != null) {
            params.outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.of(effort)).build());
        }
        return generate(params.build(), timeout);
    }

    private AiResponse generate(MessageCreateParams params, Duration timeout) {
        Message message;
        try {
            message = timeout == null
                    ? client.messages().create(params)
                    : client.messages().create(params, RequestOptions.builder().timeout(timeout).build());
        } catch (AnthropicServiceException e) {
            throw new AiProviderException(AiProviderException.kindOfStatus(e.statusCode()), name + ": error HTTP " + e.statusCode(), e);
        } catch (AnthropicIoException e) {
            throw new AiProviderException(AiProviderException.Kind.TIMEOUT, name + ": sin respuesta a tiempo", e);
        } catch (RuntimeException e) {
            throw new AiProviderException(AiProviderException.Kind.ERROR, name + ": error en la llamada", e);
        }
        if (message.stopReason().filter(StopReason.REFUSAL::equals).isPresent()) {
            throw new AiProviderException(AiProviderException.Kind.RECHAZO, name + ": el modelo ha rechazado la petición");
        }
        String text = message.content().stream()
                .flatMap(block -> block.text().stream())
                .map(textBlock -> textBlock.text())
                .collect(Collectors.joining())
                .strip();
        if (text.isEmpty()) {
            throw new AiProviderException(AiProviderException.Kind.VACIA, name + ": respuesta vacía");
        }
        // inputTokens no incluye la caché: la lectura y la escritura vienen aparte.
        Usage usage = message.usage();
        return new AiResponse(text, name, new TokenUsage(
                usage.inputTokens(),
                usage.cacheReadInputTokens().orElse(0L),
                usage.cacheCreationInputTokens().orElse(0L),
                usage.outputTokens(),
                0),
                message.model().asString(),
                message.stopReason().map(ClaudeAdapter::stopReasonOf).orElse(null));
    }

    private static AiStopReason stopReasonOf(StopReason reason) {
        return switch (reason.toString()) {
            case "end_turn" -> AiStopReason.END_TURN;
            case "max_tokens" -> AiStopReason.MAX_TOKENS;
            case "refusal" -> AiStopReason.REFUSAL;
            case "tool_use" -> AiStopReason.TOOL_USE;
            case "stop_sequence" -> AiStopReason.STOP_SEQUENCE;
            case "pause_turn" -> AiStopReason.PAUSE_TURN;
            default -> AiStopReason.OTRO;
        };
    }
}
