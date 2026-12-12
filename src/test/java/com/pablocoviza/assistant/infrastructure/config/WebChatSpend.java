package com.pablocoviza.assistant.infrastructure.config;

import com.pablocoviza.assistant.application.service.CostCalculator;
import com.pablocoviza.assistant.application.service.WebChatService;
import com.pablocoviza.assistant.application.settings.WebChatSettings;
import com.pablocoviza.assistant.domain.model.AiResponse;
import com.pablocoviza.assistant.domain.model.TokenUsage;
import com.pablocoviza.assistant.domain.model.WebChatQuestion;
import com.pablocoviza.assistant.domain.model.WebChatQuestion.Speaker;
import com.pablocoviza.assistant.domain.model.WebChatQuestion.Turn;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Lo más que puede gastar un chat de la web en un mes, con los precios de assistant.pricing y su tope del día. Cada
 * mensaje, en el peor caso: el modelo más caro, las instrucciones enteras, el historial y el mensaje más largos que
 * deja pasar el chat, y la salida al tope, con otro tanto de razonamiento por si el modelo lo cobra aparte del tope
 * (Gemini no lo limita en la petición). Los tokens, a 3 caracteres cada uno: el español suele ir a unos 4, así que
 * cuenta de más. Solo cobra la respuesta que contesta: un intento fallido no suma al presupuesto.
 */
final class WebChatSpend {

    static final int CHARS_PER_TOKEN = 3;
    static final int DAYS_PER_MONTH = 31;

    private WebChatSpend() {
    }

    /** El CostCalculator de la app, con los precios de application.yml. */
    static CostCalculator costs(AssistantProperties properties) {
        return new CostCalculator(AssistantConfiguration.pricing(properties.pricing()));
    }

    /** En euros, lo más que cuesta un mensaje de ese chat. instructionsChars: lo que pueden medir sus instrucciones. */
    static BigDecimal perMessageEur(WebChatSettings chat, int instructionsChars, AssistantProperties properties) {
        CostCalculator costs = costs(properties);
        long input = ceil(instructionsChars + longestPrompt(chat).length());
        long output = chat.maxOutputTokens();
        return properties.pricing().models().keySet().stream()
                .map(provider -> costs.aiCost(new AiResponse("x", provider,
                        new TokenUsage(input, 0, 0, output, output), null, null)))
                .max(BigDecimal::compareTo)
                .orElseThrow();
    }

    /** En euros, lo más que puede gastar ese chat en un mes: cada día, hasta su tope de mensajes. */
    static BigDecimal monthlyMaxEur(WebChatSettings chat, int instructionsChars, AssistantProperties properties) {
        return perMessageEur(chat, instructionsChars, properties)
                .multiply(BigDecimal.valueOf((long) chat.maxMessagesPerDay() * DAYS_PER_MONTH))
                .setScale(2, RoundingMode.UP);
    }

    /** El mensaje más largo que llega a la IA: el historial y el mensaje al máximo que deja pasar el chat. */
    static String longestPrompt(WebChatSettings chat) {
        List<Turn> history = new ArrayList<>();
        for (int i = 0; i < chat.maxHistoryTurns(); i++) {
            history.add(new Turn(i % 2 == 0 ? Speaker.VISITOR : Speaker.ASSISTANT, "x".repeat(chat.maxHistoryTurnChars() + 1)));
        }
        return WebChatService.prompt(chat, new WebChatQuestion(chat.business(), UUID.randomUUID().toString(),
                "x".repeat(chat.maxMessageChars()), history, "203.0.113.1"));
    }

    private static long ceil(int chars) {
        return (chars + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN;
    }
}
