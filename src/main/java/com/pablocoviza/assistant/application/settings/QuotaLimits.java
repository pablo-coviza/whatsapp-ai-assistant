package com.pablocoviza.assistant.application.settings;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * maxMessagesPerContactPerDay: a partir de ahí no se contesta a ese número.
 * monthlyBudgetEur: coste variable por negocio y mes; al llegar, respuestas cortas.
 * alertPercent: porcentaje del presupuesto al que se avisa al operador.
 * hardCutPercent: porcentaje del presupuesto a partir del cual no se usa IA:
 * respuesta fija hasta el mes siguiente o hasta subir el presupuesto.
 */
public record QuotaLimits(int maxMessagesPerContactPerDay, BigDecimal monthlyBudgetEur, int alertPercent,
        int hardCutPercent) {

    public static final int DEFAULT_HARD_CUT_PERCENT = 150;

    public QuotaLimits {
        Objects.requireNonNull(monthlyBudgetEur, "monthlyBudgetEur");
        if (maxMessagesPerContactPerDay <= 0 || monthlyBudgetEur.signum() <= 0
                || alertPercent <= 0 || alertPercent >= 100 || hardCutPercent < 100) {
            throw new IllegalArgumentException("Límites de cuota no válidos");
        }
    }

    public QuotaLimits(int maxMessagesPerContactPerDay, BigDecimal monthlyBudgetEur, int alertPercent) {
        this(maxMessagesPerContactPerDay, monthlyBudgetEur, alertPercent, DEFAULT_HARD_CUT_PERCENT);
    }

    /** Coste del mes a partir del cual se corta la IA. */
    public BigDecimal hardCutEur() {
        return monthlyBudgetEur.multiply(BigDecimal.valueOf(hardCutPercent)).divide(BigDecimal.valueOf(100));
    }
}
