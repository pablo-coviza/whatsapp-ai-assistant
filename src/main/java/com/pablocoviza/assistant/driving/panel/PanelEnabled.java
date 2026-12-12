package com.pablocoviza.assistant.driving.panel;

import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** Cierto si assistant.panel.enabled es true. Si no, el panel del negocio no existe (404), como la página de alta. */
public class PanelEnabled extends SpringBootCondition {

    @Override
    public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
        boolean enabled = context.getEnvironment().getProperty("assistant.panel.enabled", Boolean.class, false);
        return enabled
                ? ConditionOutcome.match("el panel del negocio está encendido")
                : ConditionOutcome.noMatch("el panel del negocio está apagado");
    }
}
