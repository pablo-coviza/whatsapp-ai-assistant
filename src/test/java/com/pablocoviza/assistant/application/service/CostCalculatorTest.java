package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.application.settings.MetaRates;
import com.pablocoviza.assistant.application.settings.MetaRates.Category;
import com.pablocoviza.assistant.application.settings.MetaRates.Currency;
import com.pablocoviza.assistant.application.settings.ModelPrice;
import com.pablocoviza.assistant.application.settings.Pricing;
import com.pablocoviza.assistant.domain.model.AiResponse;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.BusinessMonthlyUsage;
import com.pablocoviza.assistant.domain.model.MetaPayer;
import com.pablocoviza.assistant.domain.model.TokenUsage;
import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Casos de referencia con la tarifa de Haiku 5.5 en Vertex fuera del endpoint global (eu hasta el 6/11/2026,
 * europe-west1 después: la misma), exactos al micro-dólar, y las
 * tarifas de Meta desde el 1/10/2026 (España en euros, México en dólares; docs/borradores/plantillas-whatsapp.md).
 */
class CostCalculatorTest {

    private static final ModelPrice HAIKU_EU = new ModelPrice(
            new BigDecimal("0.11"), new BigDecimal("0.011"), new BigDecimal("0.1375"), new BigDecimal("0.55"));
    private static final MetaRates SPAIN = new MetaRates(Currency.EUR,
            new BigDecimal("0.0166"), new BigDecimal("0.0166"), new BigDecimal("0.0585"));
    private static final MetaRates MEXICO = new MetaRates(Currency.USD,
            new BigDecimal("0.0085"), new BigDecimal("0.0085"), new BigDecimal("0.0397"));

    private final CostCalculator calculator = new CostCalculator(new Pricing(
            Map.of("claude-vertex", HAIKU_EU),
            new BigDecimal("0.90"),
            Map.of("es", SPAIN, "mx", MEXICO),
            1000));

    /** Chirp 3 cobra 0,016 $ por minuto, por segundos (docs/voz/01-hechos.md): 15 s son 4.000 µ$, 0,0036 €. */
    @Test
    void calculaElCosteDeTranscribirUnaNotaDeVoz() {
        assertThat(calculator.voiceCostMicroUsd(15)).isEqualByComparingTo("4000");
        assertThat(calculator.voiceCost(15)).isEqualByComparingTo("0.0036");
        assertThat(calculator.voiceCostMicroUsd(1)).isEqualByComparingTo("266.666667");
        assertThat(calculator.voiceCost(1)).isEqualByComparingTo("0.00024");
        assertThat(calculator.voiceCost(0)).isEqualByComparingTo("0");
        assertThat(calculator.voiceCost(-5)).as("nunca negativo").isEqualByComparingTo("0");
    }

    @Test
    void elPrecioDeLaVozTieneQueSerPositivo() {
        assertThatThrownBy(() -> new Pricing(Map.of(), new BigDecimal("0.90"), Map.of("es", SPAIN), 1000, BigDecimal.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Pricing(Map.of(), new BigDecimal("0.90"), Map.of("es", SPAIN), 1000, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** El coste de la voz gasta el presupuesto como la IA, pague quien pague los mensajes de Meta. */
    @Test
    void loQueLeCuestaAPabloElMesIncluyeLaVoz() {
        Business nora = new Business(new BusinessId("estudio-nora"), "Estudio Nora", "1", "Eres el asistente.", "Espera.");
        BusinessMonthlyUsage usage = new BusinessMonthlyUsage(10, new BigDecimal("2"), new BigDecimal("1.25"));

        assertThat(calculator.pabloMonthCost(nora, usage)).isEqualByComparingTo("3.25");
    }

    @Test
    void calculaElCosteDeEntradaYSalida() {
        // 5.000 × 0,11 + 300 × 0,55 = 550 + 165 = 715 µ$
        AiResponse response = response(TokenUsage.of(5_000, 300));

        assertThat(calculator.aiCostMicroUsd(response)).isEqualByComparingTo("715");
        // 715 × 0,90 = 643,5 µ€, redondeado a la millonésima.
        assertThat(calculator.aiCost(response)).isEqualByComparingTo("0.000644");
    }

    @Test
    void cuentaLaLecturaYLaEscrituraDeCache() {
        // 200 × 0,11 + 3.000 × 0,011 + 1.000 × 0,1375 + 100 × 0,55 = 22 + 33 + 137,5 + 55
        AiResponse response = response(new TokenUsage(200, 3_000, 1_000, 100, 0));

        assertThat(calculator.aiCostMicroUsd(response)).isEqualByComparingTo("247.5");
    }

    @Test
    void elRazonamientoSeCobraComoSalida() {
        // (100 + 400) × 0,55
        AiResponse response = response(new TokenUsage(0, 0, 0, 100, 400));

        assertThat(calculator.aiCostMicroUsd(response)).isEqualByComparingTo("275");
    }

    @Test
    void lasPrimerasMilRespuestasDelMesNoCuestanWhatsApp() {
        assertThat(calculator.whatsAppCost("ES", 0)).isEqualByComparingTo("0");
        assertThat(calculator.whatsAppCost("ES", 1000)).isEqualByComparingTo("0");
        assertThat(calculator.whatsAppCost("ES", 1001)).isEqualByComparingTo("0.0166");
        assertThat(calculator.whatsAppCost("ES", 1003)).isEqualByComparingTo("0.0498");
    }

    /**
     * Las respuestas gratis de Meta son del número (docs/demo-por-contacto.md): en el de la demo, el negocio base y sus
     * demos comparten las 1.000 del mes. A cada uno se le cuentan de pago las que pasan de las gratis del número, y como
     * mucho las suyas. Con el número para él solo, lo de siempre.
     */
    @Test
    void conElNumeroCompartidoLasGratisSonDelNumeroYNoDeCadaNegocio() {
        assertThat(calculator.whatsAppCost("ES", 200, 900)).as("el número aún tiene gratis").isEqualByComparingTo("0");
        assertThat(calculator.whatsAppCost("ES", 200, 1000)).isEqualByComparingTo("0");
        assertThat(calculator.whatsAppCost("ES", 200, 1100)).as("las 100 que pasan del número").isEqualByComparingTo("1.66");
        assertThat(calculator.whatsAppCost("ES", 50, 1100)).as("como mucho las suyas").isEqualByComparingTo("0.83");
        assertThat(calculator.whatsAppCost("ES", 1003, 1003)).isEqualByComparingTo(calculator.whatsAppCost("ES", 1003))
                .isEqualByComparingTo("0.0498");

        BusinessMonthlyUsage demo = new BusinessMonthlyUsage(121, new BigDecimal("0.5"));
        assertThat(calculator.pabloMonthCost(business("ES", MetaPayer.PABLO), demo))
                .as("con las 1.000 gratis para ella sola no pagaría nada").isEqualByComparingTo("0.5");
        assertThat(calculator.pabloMonthCost(business("ES", MetaPayer.PABLO), demo, 1121))
                .as("con el número ya pasado de las gratis, sus 121 son de pago").isEqualByComparingTo("2.5086");
        assertThat(calculator.pabloMonthCost(business("ES", MetaPayer.NEGOCIO), demo, 1121)).isEqualByComparingTo("0.5");
    }

    /** Las plantillas de utilidad se cobran desde el primer mensaje, también dentro de la ventana de 24 h. */
    @Test
    void laUtilidadYElMarketingNoTienenTramoGratis() {
        assertThat(calculator.metaCost("ES", Category.UTILIDAD, 200)).isEqualByComparingTo("3.32");
        assertThat(calculator.metaCost("ES", Category.MARKETING, 100)).isEqualByComparingTo("5.85");
    }

    /** Las listas en dólares pasan por el cambio del mes: 0,0085 $ son 0,00765 € a 0,90 €/$. */
    @Test
    void laTarifaDeMexicoVaEnDolaresYSePasaAEuros() {
        assertThat(calculator.metaMessageEur("MX", Category.UTILIDAD)).isEqualByComparingTo("0.00765");
        assertThat(calculator.metaCost("MX", Category.UTILIDAD, 200)).isEqualByComparingTo("1.53");
        assertThat(calculator.whatsAppCost("MX", 1200)).isEqualByComparingTo("1.53");
    }

    /** Un negocio típico en España: 900 respuestas (dentro de las gratis) y 200 recordatorios de utilidad. */
    @Test
    void loQueMetaLeCobraAlNegocioEsUnaEstimacionConSuTarifa() {
        Business spain = business("ES", MetaPayer.NEGOCIO);

        assertThat(calculator.businessMetaEstimate(spain, new BusinessMonthlyUsage(900, new BigDecimal("0.5"))))
                .isEqualByComparingTo("0");
        assertThat(calculator.businessMetaEstimate(spain, new BusinessMonthlyUsage(1002, new BigDecimal("0.5"))))
                .isEqualByComparingTo("0.0332");
    }

    /** Con Tech Provider los mensajes los paga el negocio: a Pablo solo le cuesta la IA. */
    @Test
    void siLosPagaElNegocioLosMensajesNoCuentanEnElPresupuesto() {
        BusinessMonthlyUsage usage = new BusinessMonthlyUsage(1002, new BigDecimal("0.5"));

        assertThat(calculator.pabloMonthCost(business("ES", MetaPayer.NEGOCIO), usage)).isEqualByComparingTo("0.5");
        assertThat(calculator.pabloMonthCost(business("ES", MetaPayer.PABLO), usage)).isEqualByComparingTo("0.5332");
        assertThat(calculator.pabloMonthCost(business("MX", MetaPayer.PABLO), usage)).isEqualByComparingTo("0.5153");
    }

    /** Sin decirlo, paga Pablo: lo prudente es contar de más. */
    @Test
    void sinDecirQuienPagaCuentaComoSiPagaraPablo() {
        Business nora = new Business(new BusinessId("estudio-nora"), "Estudio Nora", "1", "Eres el asistente.", "Espera.");

        assertThat(nora.metaPayer()).isEqualTo(MetaPayer.PABLO);
        assertThat(nora.country()).isEqualTo("ES");
        assertThat(calculator.pabloMonthCost(nora, new BusinessMonthlyUsage(1001, BigDecimal.ZERO)))
                .isEqualByComparingTo("0.0166");
    }

    @Test
    void fallaSiUnProveedorNoTienePrecio() {
        assertThatThrownBy(() -> calculator.aiCost(new AiResponse("hola", "desconocido", TokenUsage.of(1, 1))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void fallaSiUnPaisNoTieneTarifa() {
        assertThatThrownBy(() -> calculator.whatsAppCost("AR", 2000)).isInstanceOf(IllegalStateException.class);
        assertThat(calculator.hasRatesFor("AR")).isFalse();
        assertThat(calculator.hasRatesFor("MX")).isTrue();
    }

    @Test
    void unaTarifaSinAlgunTipoDeTokenNoSeAcepta() {
        assertThatThrownBy(() -> new ModelPrice(new BigDecimal("0.11"), null, new BigDecimal("0.1375"), new BigDecimal("0.55")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sinLaTarifaDeEspanaNoSeAcepta() {
        assertThatThrownBy(() -> new Pricing(Map.of(), new BigDecimal("0.90"), Map.of("mx", MEXICO), 1000))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ES");
        assertThatThrownBy(() -> new MetaRates(Currency.EUR, new BigDecimal("0.0166"), null, new BigDecimal("0.0585")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static Business business(String country, MetaPayer payer) {
        return new Business(new BusinessId("estudio-nora"), "Estudio Nora", "1", "Eres el asistente.", "Espera.",
                null, null, null, country, payer);
    }

    private static AiResponse response(TokenUsage usage) {
        return new AiResponse("hola", "claude-vertex", usage);
    }
}
