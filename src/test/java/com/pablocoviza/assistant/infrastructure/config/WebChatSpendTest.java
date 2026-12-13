package com.pablocoviza.assistant.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.settings.QuotaLimits;
import com.pablocoviza.assistant.application.settings.WebChatSettings;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * La web es pública: un bot no puede gastar el presupuesto del mes de un negocio y dejarlo sin su asistente de
 * WhatsApp, que comparte ese presupuesto (decidido por Pablo el 26/10/2026). Lo acota el tope del día del chat. Con
 * los precios de application.yml y los topes por defecto de chat-web-plantilla.yml, lo más que puede gastar la web de
 * un cliente al mes no pasa de un tercio del presupuesto por defecto. La cifra va también en la plantilla:
 * si cambian los precios o los topes, esta prueba obliga a ponerla al día.
 */
class WebChatSpendTest {

    @Test
    void conLosTopesPorDefectoLaWebNoGastaMasDeUnTercioDelPresupuesto() throws IOException {
        AssistantProperties properties = WebChatsConfigTest.properties(Map.of());
        AssistantProperties.WebChatTemplate template = properties.webChatTemplate();
        WebChatSettings chat = WebChatConfiguration.settings("peluqueria-lola", clientChat(), properties, limits(properties));

        BigDecimal month = WebChatSpend.monthlyMaxEur(chat, template.maxInstructionsChars(), properties);
        BigDecimal third = properties.quotas().monthlyBudgetEur().divide(BigDecimal.valueOf(3), 2, RoundingMode.DOWN);

        assertThat(chat.maxMessagesPerDay()).isEqualTo(template.maxMessagesPerDay());
        assertThat(month).as("lo más que gasta la web al mes, frente a un tercio del presupuesto").isLessThanOrEqualTo(third);
        String figure = month.toPlainString().replace('.', ',') + " €";
        assertThat(Files.readString(Path.of("src/main/resources/chat-web-plantilla.yml"))).contains("como mucho " + figure);
    }

    /** Con el tope del día de antes (200), la web podía gastarse más de un tercio: por eso se bajó. */
    @Test
    void conElTopeDeAntesSePasaba() {
        AssistantProperties properties = WebChatsConfigTest.properties(Map.of());
        Map<String, Object> before = new HashMap<>(Map.of("max-messages-per-day", 200));
        AssistantProperties.WebChatConfig config = clientChat(before);
        WebChatSettings chat = WebChatConfiguration.settings("peluqueria-lola", config, properties, limits(properties));

        BigDecimal month = WebChatSpend.monthlyMaxEur(chat, properties.webChatTemplate().maxInstructionsChars(), properties);

        assertThat(month).isGreaterThan(properties.quotas().monthlyBudgetEur().divide(BigDecimal.valueOf(3), 2,
                RoundingMode.DOWN));
    }

    private static QuotaLimits limits(AssistantProperties properties) {
        AssistantProperties.Quotas q = properties.quotas();
        return new QuotaLimits(q.maxMessagesPerContactPerDay(), q.monthlyBudgetEur(), q.alertPercent(), q.hardCutPercent());
    }

    private static AssistantProperties.WebChatConfig clientChat() {
        return clientChat(Map.of());
    }

    /** Un chat de cliente con lo justo; los topes, los de la plantilla salvo el día, si se da. */
    private static AssistantProperties.WebChatConfig clientChat(Map<String, Object> overrides) {
        Integer perDay = (Integer) overrides.get("max-messages-per-day");
        return new AssistantProperties.WebChatConfig(true, List.of("https://peluquerialola.example"),
                "Peluquería Lola", "Eres el asistente de la web de Peluquería Lola.", null, null, null, null, null, null,
                null, perDay, null, null, false, null);
    }
}
