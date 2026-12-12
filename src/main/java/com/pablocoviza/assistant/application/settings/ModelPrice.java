package com.pablocoviza.assistant.application.settings;

import java.math.BigDecimal;
import java.util.stream.Stream;

/**
 * Dólares por millón de tokens, con la tarifa de la región que se usa de
 * verdad (en Vertex, la UE cuesta un 10 % más que el endpoint global). El
 * razonamiento se cobra como salida.
 */
public record ModelPrice(
        BigDecimal inputUsdPerMillion,
        BigDecimal cacheReadUsdPerMillion,
        BigDecimal cacheWriteUsdPerMillion,
        BigDecimal outputUsdPerMillion) {

    public ModelPrice {
        if (Stream.of(inputUsdPerMillion, cacheReadUsdPerMillion, cacheWriteUsdPerMillion, outputUsdPerMillion)
                .anyMatch(price -> price == null || price.signum() < 0)) {
            throw new IllegalArgumentException("Falta un precio o es negativo");
        }
    }
}
