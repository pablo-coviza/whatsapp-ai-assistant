package com.pablocoviza.assistant.domain.model;

import java.util.Locale;

/**
 * Quién paga a Meta los mensajes de WhatsApp de un negocio. Con Pablo como Tech Provider, Meta se los cobra al
 * negocio en su propia tarjeta (NEGOCIO) y no cuentan en el presupuesto que Pablo le pone a su IA. Mientras el
 * número cuelga de la cuenta de WhatsApp de Pablo (la demo, las pruebas de staging), los paga Pablo (PABLO) y sí
 * cuentan. Sin decirlo, PABLO: lo prudente es contar de más, no de menos (prioridad 1 de CLAUDE.md).
 */
public enum MetaPayer {
    NEGOCIO, PABLO;

    public static final MetaPayer DEFAULT = PABLO;

    /** «negocio» o «pablo», da igual mayúsculas; vacío, el valor por defecto. Otra cosa no se acepta. */
    public static MetaPayer parse(String value) {
        if (value == null || value.isBlank()) {
            return DEFAULT;
        }
        return switch (value.strip().toLowerCase(Locale.ROOT)) {
            case "negocio" -> NEGOCIO;
            case "pablo" -> PABLO;
            default -> throw new IllegalArgumentException("meta-payer solo admite «negocio» o «pablo», no «" + value + "»");
        };
    }
}
