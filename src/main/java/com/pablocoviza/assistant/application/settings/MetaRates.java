package com.pablocoviza.assistant.application.settings;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Lo que cobra Meta por cada mensaje de WhatsApp en un país, por categoría (docs/borradores/plantillas-whatsapp.md,
 * «Precio según la categoría»). Desde el 1/10/2026: el servicio (una respuesta libre dentro de las 24 h) es gratis
 * hasta las primeras freeServiceMessagesPerMonth de Pricing y se cobra después; la utilidad (una plantilla, por
 * ejemplo un recordatorio) se cobra siempre, también con la ventana abierta; el marketing, siempre y más caro. En la
 * moneda de la lista de Meta de ese país: EUR en España, USD en Hispanoamérica.
 */
public record MetaRates(Currency currency, BigDecimal service, BigDecimal utility, BigDecimal marketing) {

    public enum Currency { EUR, USD }

    public enum Category { SERVICIO, UTILIDAD, MARKETING }

    public MetaRates {
        Objects.requireNonNull(currency, "currency");
        if (Stream.of(service, utility, marketing).anyMatch(price -> price == null || price.signum() < 0)) {
            throw new IllegalArgumentException("Falta una tarifa de Meta o es negativa");
        }
    }

    public BigDecimal of(Category category) {
        return switch (category) {
            case SERVICIO -> service;
            case UTILIDAD -> utility;
            case MARKETING -> marketing;
        };
    }
}
