package com.pablocoviza.assistant.domain.model;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Consumo de un negocio en un mes: respuestas enviadas, coste de IA y coste de transcribir notas de voz, que se guarda
 * aparte para que los eventos sigan cuadrando (docs/voz/03-diseno.md, 3.13). El coste de WhatsApp no se guarda: sale
 * de las respuestas y la tarifa.
 */
public record BusinessMonthlyUsage(long replies, BigDecimal aiCost, BigDecimal voiceCost) {

    public static final BusinessMonthlyUsage NONE = new BusinessMonthlyUsage(0, BigDecimal.ZERO);

    public BusinessMonthlyUsage {
        Objects.requireNonNull(aiCost, "aiCost");
        Objects.requireNonNull(voiceCost, "voiceCost");
    }

    public BusinessMonthlyUsage(long replies, BigDecimal aiCost) {
        this(replies, aiCost, BigDecimal.ZERO);
    }

    /** Lo que ha costado el mes en IA y en voz, sin los mensajes de Meta. */
    public BigDecimal aiAndVoiceCost() {
        return aiCost.add(voiceCost);
    }
}
