package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.settings.DemoSettings;
import com.pablocoviza.assistant.application.settings.MetaRates;
import com.pablocoviza.assistant.application.settings.Pricing;
import com.pablocoviza.assistant.application.settings.QuotaLimits;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.BusinessMonthlyUsage;
import com.pablocoviza.assistant.domain.model.MetaPayer;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.QuotaDecision;
import com.pablocoviza.assistant.driven.memory.InMemoryUsageRepository;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Map;
import org.junit.jupiter.api.Test;

class QuotaPolicyTest {

    private static final BusinessId BUSINESS = new BusinessId("estudio-nora");
    /** Sin decir quién paga a Meta: Pablo, que es lo prudente. */
    private static final Business NORA = new Business(BUSINESS, "Estudio Nora", "1", "Eres el asistente.", "Espera.");
    /** Con Tech Provider: los mensajes los paga el negocio en su tarjeta. */
    private static final Business NORA_TECH_PROVIDER = new Business(BUSINESS, "Estudio Nora", "1", "Eres el asistente.",
            "Espera.", null, null, null, "ES", MetaPayer.NEGOCIO);
    private static final ContactPseudonym CONTACT = new ContactPseudonym("seudonimoContacto01");
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 14);
    private static final YearMonth MONTH = YearMonth.of(2026, 10);

    private static final CostCalculator COSTS = new CostCalculator(new Pricing(Map.of(), new BigDecimal("0.90"),
            Map.of("ES", new MetaRates(MetaRates.Currency.EUR, new BigDecimal("0.0166"), new BigDecimal("0.0166"),
                    new BigDecimal("0.0585"))), 1000));

    private final InMemoryUsageRepository usage = new InMemoryUsageRepository();
    private final QuotaPolicy policy = new QuotaPolicy(usage, new QuotaLimits(3, new BigDecimal("30"), 80), COSTS);

    @Test
    void contestaHastaElLimiteDiarioDelContactoYLuegoNo() {
        assertThat(policy.evaluate(NORA, CONTACT, TODAY, MONTH)).isEqualTo(QuotaDecision.REPLY);
        assertThat(policy.evaluate(NORA, CONTACT, TODAY, MONTH)).isEqualTo(QuotaDecision.REPLY);
        assertThat(policy.evaluate(NORA, CONTACT, TODAY, MONTH)).isEqualTo(QuotaDecision.REPLY);
        assertThat(policy.evaluate(NORA, CONTACT, TODAY, MONTH)).isEqualTo(QuotaDecision.DO_NOT_REPLY);
    }

    @Test
    void elLimiteDelContactoSeReiniciaCadaDia() {
        for (int i = 0; i < 4; i++) {
            policy.evaluate(NORA, CONTACT, TODAY, MONTH);
        }

        assertThat(policy.evaluate(NORA, CONTACT, TODAY.plusDays(1), MONTH)).isEqualTo(QuotaDecision.REPLY);
    }

    @Test
    void elLimiteEsPorContactoYNoAfectaAOtros() {
        for (int i = 0; i < 4; i++) {
            policy.evaluate(NORA, CONTACT, TODAY, MONTH);
        }

        assertThat(policy.evaluate(NORA, new ContactPseudonym("seudonimoContacto02"), TODAY, MONTH))
                .isEqualTo(QuotaDecision.REPLY);
    }

    @Test
    void alLlegarAlTopeDuroDel150PorCientoContestaSinIa() {
        usage.addBusinessUsage(BUSINESS, MONTH, 0, new BigDecimal("45"));

        assertThat(policy.evaluate(NORA, CONTACT, TODAY, MONTH)).isEqualTo(QuotaDecision.CANNED_BUDGET);
    }

    @Test
    void conElPresupuestoAgotadoContestaCorto() {
        usage.addBusinessUsage(BUSINESS, MONTH, 0, new BigDecimal("30"));

        assertThat(policy.evaluate(NORA, CONTACT, TODAY, MONTH)).isEqualTo(QuotaDecision.REPLY_SHORT);
    }

    @Test
    void elPresupuestoCuentaTambienLoQueCobraWhatsApp() {
        // 1.000 gratis + 1.000 de pago × 0,0166 = 16,60 €, más 13,40 € de IA: 30 €.
        usage.addBusinessUsage(BUSINESS, MONTH, 2000, new BigDecimal("13.40"));

        assertThat(policy.evaluate(NORA, CONTACT, TODAY, MONTH)).isEqualTo(QuotaDecision.REPLY_SHORT);
    }

    /** Con Tech Provider, Meta se los cobra al negocio: no gastan el presupuesto de Pablo. */
    @Test
    void loQueCobraWhatsAppNoCuentaSiLoPagaElNegocio() {
        usage.addBusinessUsage(BUSINESS, MONTH, 2000, new BigDecimal("13.40"));

        assertThat(policy.evaluate(NORA_TECH_PROVIDER, CONTACT, TODAY, MONTH)).isEqualTo(QuotaDecision.REPLY);
    }

    /** Transcribir notas de voz gasta el mismo presupuesto que la IA (docs/voz/03-diseno.md, 3.13). */
    @Test
    void elCosteDeLaVozGastaElPresupuesto() {
        usage.addBusinessUsage(BUSINESS, MONTH, 0, new BigDecimal("27"));
        assertThat(policy.evaluate(NORA, CONTACT, TODAY, MONTH)).isEqualTo(QuotaDecision.REPLY);

        BusinessMonthlyUsage total = policy.spendVoice(NORA, MONTH, new BigDecimal("3"));

        assertThat(total.voiceCost()).isEqualByComparingTo("3");
        assertThat(total.aiCost()).as("aparte del coste de la IA").isEqualByComparingTo("27");
        assertThat(policy.evaluate(NORA, CONTACT, TODAY, MONTH)).isEqualTo(QuotaDecision.REPLY_SHORT);
        assertThat(policy.monthCost(NORA, MONTH)).isEqualByComparingTo("30");
        policy.spendVoice(NORA, MONTH, new BigDecimal("15"));
        assertThat(policy.evaluate(NORA, CONTACT, TODAY, MONTH)).isEqualTo(QuotaDecision.CANNED_BUDGET);
    }

    @Test
    void elPresupuestoEsPorNegocio() {
        usage.addBusinessUsage(new BusinessId("otro-negocio"), MONTH, 0, new BigDecimal("50"));

        assertThat(policy.evaluate(NORA, CONTACT, TODAY, MONTH)).isEqualTo(QuotaDecision.REPLY);
    }

    // La demo por contacto (docs/demo-por-contacto.md), con los números de application.yml: el presupuesto de un negocio
    // es de 10 € con el tope duro al 200 %; cada demo, 2 € (corto) y 4 € (tope duro); todas juntas con el base, 20 €.

    private static final BusinessId BASE = new BusinessId("barberia-norte");
    private static final Business NORTE = new Business(BASE, "Barbería Norte", "2", "Eres el asistente.", "Espera.");
    private static final Business LOLA = demo("peluqueria-lola", "Peluquería Lola");
    private static final Business SUR = demo("barberia-sur", "Barbería Sur");
    private static final QuotaLimits LIMITS = new QuotaLimits(30, new BigDecimal("10"), 80, 200);

    private final QuotaPolicy demoPolicy = demoPolicy(new DemoSettings(BASE, Duration.ofDays(7), "Saludo"));

    /** Una demo por contacto: el negocio virtual «demo-…», en el número de la base, y paga a Meta como Pablo. */
    private static Business demo(String id, String name) {
        return new Business(new BusinessId("demo-" + id), name, "2", "Eres el asistente de " + name + ".", "Espera.");
    }

    private QuotaPolicy demoPolicy(DemoSettings settings) {
        return new QuotaPolicy(usage, LIMITS, COSTS, settings);
    }

    private static QuotaDecision evaluate(QuotaPolicy policy, Business business) {
        return policy.evaluate(business, CONTACT, TODAY, MONTH);
    }

    /** Cada demo, su presupuesto de 2 €: modo corto al 100 % y tope duro al 200 % (4 €), como un negocio con 2 €. */
    @Test
    void cadaDemoTieneSuPresupuestoDe2EurosConModoCortoYTopeDuroAl200() {
        assertThat(demoPolicy.limitsFor(LOLA)).isEqualTo(new QuotaLimits(30, new BigDecimal("2"), 80, 200));
        assertThat(demoPolicy.limitsFor(LOLA).hardCutEur()).isEqualByComparingTo("4");
        assertThat(demoPolicy.limitsFor(NORTE)).as("el negocio base, el de siempre").isEqualTo(LIMITS);
        assertThat(demoPolicy.limitsFor(NORA)).isEqualTo(LIMITS);

        demoPolicy.spend(LOLA, MONTH, 0, new BigDecimal("1.99"));
        assertThat(evaluate(demoPolicy, LOLA)).isEqualTo(QuotaDecision.REPLY);
        demoPolicy.spend(LOLA, MONTH, 0, new BigDecimal("0.01"));
        assertThat(evaluate(demoPolicy, LOLA)).as("a los 2 €").isEqualTo(QuotaDecision.REPLY_SHORT);
        demoPolicy.spend(LOLA, MONTH, 0, new BigDecimal("1.99"));
        assertThat(evaluate(demoPolicy, LOLA)).isEqualTo(QuotaDecision.REPLY_SHORT);
        demoPolicy.spend(LOLA, MONTH, 0, new BigDecimal("0.01"));
        assertThat(evaluate(demoPolicy, LOLA)).as("a los 4 €").isEqualTo(QuotaDecision.CANNED_BUDGET);

        assertThat(evaluate(demoPolicy, SUR)).as("el presupuesto es de cada demo").isEqualTo(QuotaDecision.REPLY);
        assertThat(evaluate(demoPolicy, NORTE)).as("y el base tiene el suyo, de 10 €").isEqualTo(QuotaDecision.REPLY);
    }

    /** Lo que gasta una demo se suma a ella y al total de las demos de su base; lo del base, solo al base. */
    @Test
    void elGastoDeUnaDemoCuentaTambienEnElTotalDeLasDemosDeSuBase() {
        demoPolicy.spend(LOLA, MONTH, 1, new BigDecimal("0.5"));
        demoPolicy.spend(SUR, MONTH, 2, new BigDecimal("0.25"));
        demoPolicy.spend(NORTE, MONTH, 4, new BigDecimal("1"));
        demoPolicy.spend(NORA, MONTH, 8, new BigDecimal("2"));

        assertThat(usage.businessUsage(LOLA.id(), MONTH)).isEqualTo(new BusinessMonthlyUsage(1, new BigDecimal("0.5")));
        assertThat(usage.businessUsage(SUR.id(), MONTH)).isEqualTo(new BusinessMonthlyUsage(2, new BigDecimal("0.25")));
        assertThat(usage.demosUsage(BASE, MONTH)).isEqualTo(new BusinessMonthlyUsage(3, new BigDecimal("0.75")));
        assertThat(usage.businessUsage(BASE, MONTH)).isEqualTo(new BusinessMonthlyUsage(4, new BigDecimal("1")));
        assertThat(demoPolicy.demosTotalCost(LOLA, MONTH)).isEqualByComparingTo("1.75");
    }

    /** La voz de una demo cuenta en su presupuesto y en el tope de todas las demos juntas. */
    @Test
    void elCosteDeLaVozDeUnaDemoCuentaEnElTopeDeLasDemosJuntas() {
        QuotaPolicy policy = demoPolicy(new DemoSettings(BASE, Duration.ofDays(7), "Saludo", "Saludo", null, null, null, null,
                new BigDecimal("8"), new BigDecimal("20"), Duration.ofDays(30)));
        policy.spend(LOLA, MONTH, 0, new BigDecimal("9.99"));
        policy.spend(NORTE, MONTH, 0, new BigDecimal("9.99"));
        assertThat(evaluate(policy, SUR)).isEqualTo(QuotaDecision.REPLY);

        BusinessMonthlyUsage sur = policy.spendVoice(SUR, MONTH, new BigDecimal("0.02"));

        assertThat(sur.voiceCost()).isEqualByComparingTo("0.02");
        assertThat(usage.demosUsage(BASE, MONTH).voiceCost()).isEqualByComparingTo("0.02");
        assertThat(policy.demosTotalCost(NORTE, MONTH)).isEqualByComparingTo("20");
        assertThat(evaluate(policy, SUR)).isEqualTo(QuotaDecision.CANNED_DEMOS_TOTAL);
        policy.spendVoice(NORTE, MONTH, new BigDecimal("0.5"));
        assertThat(usage.businessUsage(BASE, MONTH).voiceCost()).as("la voz del base va al base").isEqualByComparingTo("0.5");
        assertThat(usage.demosUsage(BASE, MONTH).voiceCost()).as("y no al total de sus demos").isEqualByComparingTo("0.02");
        assertThat(policy.demosTotalCost(NORTE, MONTH)).isEqualByComparingTo("20.5");
    }

    /** Dos demos y el base gastan, juntos, 20 € como mucho: entonces las tres contestan la respuesta fija. */
    @Test
    void entreDosDemosYElBaseGastanComoMucho20EurosAlMes() {
        // Con 8 € por demo, para que lo que corte sea el tope de todas juntas y no el de cada una.
        QuotaPolicy policy = demoPolicy(new DemoSettings(BASE, Duration.ofDays(7), "Saludo", "Saludo", null, null, null, null,
                new BigDecimal("8"), new BigDecimal("20"), Duration.ofDays(30)));
        policy.spend(LOLA, MONTH, 0, new BigDecimal("9.99"));
        policy.spend(SUR, MONTH, 0, new BigDecimal("9.99"));

        assertThat(evaluate(policy, LOLA)).isEqualTo(QuotaDecision.REPLY_SHORT);
        assertThat(evaluate(policy, SUR)).isEqualTo(QuotaDecision.REPLY_SHORT);
        assertThat(evaluate(policy, NORTE)).isEqualTo(QuotaDecision.REPLY);

        policy.spend(SUR, MONTH, 0, new BigDecimal("0.02"));

        assertThat(evaluate(policy, LOLA)).isEqualTo(QuotaDecision.CANNED_DEMOS_TOTAL);
        assertThat(evaluate(policy, SUR)).isEqualTo(QuotaDecision.CANNED_DEMOS_TOTAL);
        assertThat(evaluate(policy, NORTE)).as("el base cuenta en el tope y también se corta")
                .isEqualTo(QuotaDecision.CANNED_DEMOS_TOTAL);
        assertThat(evaluate(policy, NORA)).as("un negocio con su número no se entera").isEqualTo(QuotaDecision.REPLY);
        assertThat(policy.demosTotalCost(NORTE, MONTH)).isEqualByComparingTo("20");
        assertThat(policy.demosTotalBudget()).isEqualByComparingTo("20");
    }

    /** Con los 2 € de application.yml: lo que gasta el negocio base también llena el tope de las demos. */
    @Test
    void loQueGastaElBaseCuentaEnElTopeDeLasDemos() {
        demoPolicy.spend(LOLA, MONTH, 0, new BigDecimal("3.9"));
        demoPolicy.spend(SUR, MONTH, 0, new BigDecimal("3.9"));
        demoPolicy.spend(NORTE, MONTH, 0, new BigDecimal("12.19"));
        assertThat(evaluate(demoPolicy, LOLA)).as("19,99 €: cada demo, en su modo corto").isEqualTo(QuotaDecision.REPLY_SHORT);

        demoPolicy.spend(NORTE, MONTH, 0, new BigDecimal("0.01"));

        assertThat(evaluate(demoPolicy, LOLA)).as("sus 3,90 € no llegan a su tope, pero el número sí")
                .isEqualTo(QuotaDecision.CANNED_DEMOS_TOTAL);
    }

    /**
     * Las 1.000 respuestas gratis del mes son del número: si el base ya las ha gastado, las de una demo son de pago desde
     * la primera (121 × 0,0166 € = 2,0086 €, su modo corto), aunque ella sola no llegue a 1.000.
     */
    @Test
    void lasRespuestasGratisDeMetaSonDelNumeroYNoDeCadaDemo() {
        demoPolicy.spend(NORTE, MONTH, 1000, BigDecimal.ZERO);
        demoPolicy.spend(LOLA, MONTH, 121, BigDecimal.ZERO);

        assertThat(demoPolicy.monthCost(LOLA, MONTH)).isEqualByComparingTo("2.0086");
        assertThat(evaluate(demoPolicy, LOLA)).isEqualTo(QuotaDecision.REPLY_SHORT);
        assertThat(demoPolicy.monthCost(NORTE, MONTH)).as("al base, como mucho las 121 que pasan del número")
                .isEqualByComparingTo("2.0086");
        assertThat(demoPolicy.demosTotalCost(NORTE, MONTH)).as("el número paga 121, no 242").isEqualByComparingTo("2.0086");
    }

    /** Dos demos no tienen 1.000 gratis cada una: con 600 y 600 el número pasa en 200, y a cada una le cuentan esas 200. */
    @Test
    void dosDemosNoTienenMilRespuestasGratisCadaUna() {
        demoPolicy.spend(LOLA, MONTH, 600, BigDecimal.ZERO);
        demoPolicy.spend(SUR, MONTH, 600, BigDecimal.ZERO);

        assertThat(demoPolicy.monthCost(LOLA, MONTH)).isEqualByComparingTo("3.32");
        assertThat(demoPolicy.monthCost(SUR, MONTH)).isEqualByComparingTo("3.32");
        assertThat(evaluate(demoPolicy, LOLA)).isEqualTo(QuotaDecision.REPLY_SHORT);
        assertThat(demoPolicy.demosTotalCost(LOLA, MONTH)).isEqualByComparingTo("3.32");
        // Un negocio con su número sigue teniendo sus 1.000: 600 respuestas no le cuestan nada.
        usage.addBusinessUsage(BUSINESS, MONTH, 600, BigDecimal.ZERO);
        assertThat(demoPolicy.monthCost(NORA, MONTH)).isEqualByComparingTo("0");
    }

    /** Sin demo, un «demo-…» sería un negocio más: nada de lo del número de la demo. */
    @Test
    void conLaDemoApagadaNoHayNadaDeLoDelNumeroDeLaDemo() {
        QuotaPolicy off = demoPolicy(new DemoSettings(null, Duration.ofDays(7), "Saludo"));
        off.spend(LOLA, MONTH, 0, new BigDecimal("2"));

        assertThat(off.limitsFor(LOLA)).isEqualTo(LIMITS);
        assertThat(evaluate(off, LOLA)).isEqualTo(QuotaDecision.REPLY);
        assertThat(usage.demosUsage(BASE, MONTH)).isEqualTo(BusinessMonthlyUsage.NONE);
        assertThat(off.demosTotalBudget()).isNull();
    }
}
