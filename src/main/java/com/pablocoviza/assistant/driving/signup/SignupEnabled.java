package com.pablocoviza.assistant.driving.signup;

import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** Cierto si assistant.signup.enabled es true. Si no, la página de alta no existe (404), como el chat de la web. */
public class SignupEnabled extends SpringBootCondition {

    @Override
    public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
        boolean enabled = context.getEnvironment().getProperty("assistant.signup.enabled", Boolean.class, false);
        return enabled
                ? ConditionOutcome.match("la página de alta está encendida")
                : ConditionOutcome.noMatch("la página de alta está apagada");
    }
}
