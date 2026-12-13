package com.pablocoviza.assistant.application.settings;

import com.pablocoviza.assistant.domain.model.BusinessId;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * El audio de un chat de la web (docs/chat-web-api.md, «Audio»; decidido por Pablo el 12/12/2026). chat: el id del
 * chat. maxDuration: lo más que puede durar un audio (30 s). maxBytes: lo más que puede pesar. Los topes, todos por
 * día: maxPerConversationPerDay (5), maxPerIpPerDay (10) y maxPerDay, los del chat entero (100). monthlyBudgetEur: lo
 * que el chat puede gastar en transcripción al mes (1 €); alertPercent: a qué porcentaje se avisa a Pablo.
 * languages: los idiomas que se esperan, por orden (es-ES y en-US: la lista de WhatsApp es otra y no se toca).
 * maxTranscriptChars: a cuánto se corta el texto antes de devolverlo (lo que admite un mensaje escrito del chat).
 */
public record WebChatAudioSettings(BusinessId chat, Duration maxDuration, int maxBytes, int maxPerConversationPerDay,
        int maxPerIpPerDay, int maxPerDay, BigDecimal monthlyBudgetEur, int alertPercent, List<String> languages,
        int maxTranscriptChars) {

    public static final Duration DEFAULT_MAX_DURATION = Duration.ofSeconds(30);
    /** Medio mega: 30 s de Opus o de AAC a la calidad que pide el chat (32 kbit/s) pesan unos 120 kB. */
    public static final int DEFAULT_MAX_BYTES = 512 * 1024;
    public static final int DEFAULT_MAX_PER_CONVERSATION_PER_DAY = 5;
    public static final int DEFAULT_MAX_PER_IP_PER_DAY = 10;
    public static final int DEFAULT_MAX_PER_DAY = 100;
    public static final BigDecimal DEFAULT_MONTHLY_BUDGET_EUR = BigDecimal.ONE;
    public static final int DEFAULT_ALERT_PERCENT = 80;
    public static final List<String> DEFAULT_LANGUAGES = List.of("es-ES", "en-US");

    public WebChatAudioSettings {
        Objects.requireNonNull(chat, "chat");
        languages = languages == null ? List.of() : List.copyOf(languages);
        // Una llamada a Chirp 3 no admite más de un minuto: con margen, 58 s, como en WhatsApp.
        if (maxDuration == null || !maxDuration.isPositive() || maxDuration.compareTo(Duration.ofSeconds(58)) > 0
                || maxBytes < 1 || maxPerConversationPerDay < 1 || maxPerIpPerDay < 1 || maxPerDay < 1
                || monthlyBudgetEur == null || monthlyBudgetEur.signum() <= 0 || alertPercent < 1 || alertPercent > 100
                || languages.isEmpty() || maxTranscriptChars < 1) {
            throw new IllegalArgumentException("Ajustes del audio del chat de la web " + chat.value() + " no válidos");
        }
    }
}
