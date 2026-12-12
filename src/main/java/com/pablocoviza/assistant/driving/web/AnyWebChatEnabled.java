package com.pablocoviza.assistant.driving.web;

import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Cierto si algún chat de assistant.web-chats tiene enabled a true. Si no hay ninguno, no existen ni la ruta
 * /web/chat ni su CORS, como cuando no había chat.
 */
public class AnyWebChatEnabled extends SpringBootCondition {

    @Override
    public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
        Map<String, Switch> chats = Binder.get(context.getEnvironment())
                .bind("assistant.web-chats", Bindable.mapOf(String.class, Switch.class))
                .orElse(Map.of());
        return chats.entrySet().stream()
                .filter(chat -> chat.getValue().enabled())
                .findFirst()
                .map(chat -> ConditionOutcome.match("chat de la web " + chat.getKey() + " encendido"))
                .orElseGet(() -> ConditionOutcome.noMatch("ningún chat de la web encendido"));
    }

    /** Solo el interruptor: el resto lo valida WebChatConfiguration. */
    public record Switch(boolean enabled) {
    }
}
