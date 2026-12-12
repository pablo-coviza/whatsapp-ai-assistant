package com.pablocoviza.assistant.driving.internal;

import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** assistant.tick.enabled: sin él, el tick de los recordatorios no existe (404). */
public class TickEnabled extends SpringBootCondition {

    @Override
    public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
        boolean enabled = context.getEnvironment().getProperty("assistant.tick.enabled", Boolean.class, false);
        return enabled
                ? ConditionOutcome.match("el tick de los recordatorios está encendido")
                : ConditionOutcome.noMatch("el tick de los recordatorios está apagado");
    }
}
