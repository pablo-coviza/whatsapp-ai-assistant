package com.pablocoviza.assistant.application.settings;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Precios para el registro de costes. modelPrices va por nombre de proveedor,
 * en dólares; usdToEur es el cambio del mes. metaRates: lo que cobra Meta por
 * mensaje en cada país (código ISO de dos letras, en mayúsculas; España es
 * obligatoria), y freeServiceMessagesPerMonth, las respuestas del mes que no
 * se cobran por número. voiceUsdPerMinute: lo que cuesta transcribir un minuto
 * de nota de voz, en dólares; se cobra por segundos.
 */
public record Pricing(
        Map<String, ModelPrice> modelPrices,
        BigDecimal usdToEur,
        Map<String, MetaRates> metaRates,
        long freeServiceMessagesPerMonth,
        BigDecimal voiceUsdPerMinute) {

    public static final String SPAIN = "ES";
    /** Chirp 3 en Speech-to-Text V2: 0,016 $ por minuto, facturado por segundos (docs/voz/01-hechos.md). */
    public static final BigDecimal DEFAULT_VOICE_USD_PER_MINUTE = new BigDecimal("0.016");

    /** Con el precio de la voz de Chirp 3. */
    public Pricing(Map<String, ModelPrice> modelPrices, BigDecimal usdToEur, Map<String, MetaRates> metaRates,
            long freeServiceMessagesPerMonth) {
        this(modelPrices, usdToEur, metaRates, freeServiceMessagesPerMonth, DEFAULT_VOICE_USD_PER_MINUTE);
    }

    public Pricing {
        modelPrices = Map.copyOf(Objects.requireNonNull(modelPrices, "modelPrices"));
        metaRates = Map.copyOf(Objects.requireNonNull(metaRates, "metaRates").entrySet().stream()
                .collect(Collectors.toMap(e -> e.getKey().strip().toUpperCase(Locale.ROOT), Map.Entry::getValue)));
        if (usdToEur == null || usdToEur.signum() <= 0) {
            throw new IllegalArgumentException("Tipo de cambio no válido");
        }
        if (!metaRates.containsKey(SPAIN)) {
            throw new IllegalArgumentException("Faltan las tarifas de Meta de España (ES)");
        }
        if (freeServiceMessagesPerMonth < 0) {
            throw new IllegalArgumentException("Precios de WhatsApp no válidos");
        }
        if (voiceUsdPerMinute == null || voiceUsdPerMinute.signum() <= 0) {
            throw new IllegalArgumentException("Precio de la transcripción de voz no válido");
        }
    }
}
