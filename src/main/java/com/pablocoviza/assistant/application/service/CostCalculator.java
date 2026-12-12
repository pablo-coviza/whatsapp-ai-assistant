package com.pablocoviza.assistant.application.service;

import com.pablocoviza.assistant.application.settings.MetaRates;
import com.pablocoviza.assistant.application.settings.ModelPrice;
import com.pablocoviza.assistant.application.settings.Pricing;
import com.pablocoviza.assistant.domain.model.AiResponse;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessMonthlyUsage;
import com.pablocoviza.assistant.domain.model.MetaPayer;
import com.pablocoviza.assistant.domain.model.TokenUsage;
import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Lo que cuesta atender: la IA, en euros con el cambio del mes, y los mensajes de WhatsApp, con la tarifa de Meta
 * del país del negocio. Son dos cuentas distintas: lo que paga Pablo (siempre la IA; los mensajes solo si el número
 * cuelga de su cuenta de WhatsApp) es lo que gasta el presupuesto del negocio, y lo que Meta le cobra al negocio es
 * una estimación para enseñársela, no un tope.
 */
public class CostCalculator {

    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);
    private static final BigDecimal SECONDS_PER_MINUTE = BigDecimal.valueOf(60);

    private final Pricing pricing;

    public CostCalculator(Pricing pricing) {
        this.pricing = pricing;
    }

    /**
     * Micro-dólares de una llamada: tokens por precio por millón. Entrada sin
     * caché, lectura y escritura de caché, y salida más razonamiento.
     */
    public BigDecimal aiCostMicroUsd(AiResponse response) {
        ModelPrice price = pricing.modelPrices().get(response.provider());
        if (price == null) {
            // Se valida al arrancar que todos los proveedores tienen precio; esto no debería pasar.
            throw new IllegalStateException("Sin precio para el proveedor " + response.provider());
        }
        TokenUsage usage = response.usage();
        return price.inputUsdPerMillion().multiply(BigDecimal.valueOf(usage.input()))
                .add(price.cacheReadUsdPerMillion().multiply(BigDecimal.valueOf(usage.cacheRead())))
                .add(price.cacheWriteUsdPerMillion().multiply(BigDecimal.valueOf(usage.cacheWrite())))
                .add(price.outputUsdPerMillion().multiply(BigDecimal.valueOf(usage.output() + usage.thinking())));
    }

    /** En euros con el cambio del mes, a 6 decimales: es lo que suma el presupuesto. */
    public BigDecimal aiCost(AiResponse response) {
        return aiCostMicroUsd(response).multiply(pricing.usdToEur()).divide(MILLION, 6, RoundingMode.HALF_UP);
    }

    /**
     * Micro-dólares de transcribir esos segundos de nota de voz (los que factura el proveedor, ya redondeados hacia
     * arriba), a 6 decimales.
     */
    public BigDecimal voiceCostMicroUsd(long seconds) {
        return pricing.voiceUsdPerMinute().multiply(MILLION).multiply(BigDecimal.valueOf(Math.max(0, seconds)))
                .divide(SECONDS_PER_MINUTE, 6, RoundingMode.HALF_UP);
    }

    /** En euros con el cambio del mes, a 6 decimales: es lo que suma el presupuesto. */
    public BigDecimal voiceCost(long seconds) {
        return voiceCostMicroUsd(seconds).multiply(pricing.usdToEur()).divide(MILLION, 6, RoundingMode.HALF_UP);
    }

    /** Euros por mensaje de esa categoría en ese país, a 6 decimales (las listas en dólares pasan por el cambio del mes). */
    public BigDecimal metaMessageEur(String country, MetaRates.Category category) {
        MetaRates rates = pricing.metaRates().get(country);
        if (rates == null) {
            // Se valida al arrancar que cada negocio tiene tarifa en su país; esto no debería pasar.
            throw new IllegalStateException("Sin tarifas de Meta para el país " + country);
        }
        BigDecimal price = rates.of(category);
        return rates.currency() == MetaRates.Currency.USD
                ? price.multiply(pricing.usdToEur()).setScale(6, RoundingMode.HALF_UP)
                : price;
    }

    /** Lo que cobra Meta por count mensajes de esa categoría, sin tramo gratis (lo tiene solo el servicio). */
    public BigDecimal metaCost(String country, MetaRates.Category category, long count) {
        return metaMessageEur(country, category).multiply(BigDecimal.valueOf(Math.max(0, count)));
    }

    /** WhatsApp cobra cada respuesta del mes (un mensaje de servicio) a partir de las gratuitas del número. */
    public BigDecimal whatsAppCost(String country, long monthReplies) {
        return whatsAppCost(country, monthReplies, monthReplies);
    }

    /**
     * Lo que cobra WhatsApp por las replies respuestas del mes de un negocio que comparte número con otros (el negocio
     * base de la demo y sus demos por contacto): las gratis son del número, así que se cobran las que pasan de las gratis
     * en numberReplies, las del número entero. A cada negocio se le cuentan como mucho las suyas, como si fueran las
     * últimas del mes: es la cuenta prudente para su presupuesto. Con un número para él solo (numberReplies igual a
     * replies), lo de siempre.
     */
    public BigDecimal whatsAppCost(String country, long replies, long numberReplies) {
        long paid = Math.min(Math.max(0, replies), Math.max(0, numberReplies - pricing.freeServiceMessagesPerMonth()));
        return metaCost(country, MetaRates.Category.SERVICIO, paid);
    }

    /**
     * Lo que Meta le cobra al negocio ese mes, estimado con su tarifa: hoy las respuestas por encima de las gratis
     * (las plantillas se sumarán cuando el asistente las mande). Es para enseñárselo, no gasta ningún presupuesto.
     */
    public BigDecimal businessMetaEstimate(Business business, BusinessMonthlyUsage usage) {
        return whatsAppCost(business.country(), usage.replies());
    }

    /**
     * Lo que ese mes le cuesta a Pablo el negocio, que es lo que gasta su presupuesto: la IA y la voz siempre, y los
     * mensajes de Meta solo si los paga Pablo (el número cuelga de su cuenta). Con Tech Provider los paga el negocio y no cuentan.
     */
    public BigDecimal pabloMonthCost(Business business, BusinessMonthlyUsage usage) {
        return pabloMonthCost(business, usage, usage.replies());
    }

    /**
     * Lo mismo para un negocio que comparte número con otros: las respuestas gratis de Meta son del número, y
     * numberReplies son las del número entero en el mes (whatsAppCost con tres argumentos).
     */
    public BigDecimal pabloMonthCost(Business business, BusinessMonthlyUsage usage, long numberReplies) {
        BigDecimal ai = usage.aiAndVoiceCost();
        return business.metaPayer() == MetaPayer.PABLO
                ? ai.add(whatsAppCost(business.country(), usage.replies(), numberReplies))
                : ai;
    }

    public boolean hasPriceFor(String providerName) {
        return pricing.modelPrices().containsKey(providerName);
    }

    public boolean hasRatesFor(String country) {
        return pricing.metaRates().containsKey(country);
    }
}
