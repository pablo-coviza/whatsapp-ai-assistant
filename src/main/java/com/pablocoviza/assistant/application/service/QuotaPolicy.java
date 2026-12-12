package com.pablocoviza.assistant.application.service;

import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.application.settings.DemoSettings;
import com.pablocoviza.assistant.application.settings.QuotaLimits;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessMonthlyUsage;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.QuotaDecision;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;

/**
 * Decide si se contesta a un mensaje según las cuotas del contacto y del negocio, y lleva la cuenta del gasto del mes en
 * la forma en que la mira.
 *
 * <p>En el número de la demo (docs/demo-por-contacto.md; con demo encendida), además (decidido por Pablo el 5/11/2026):
 * cada demo por contacto «demo-…» tiene su presupuesto del mes (assistant.demo.monthly-budget-eur), con el modo corto al
 * 100 % y el tope duro al mismo porcentaje que el de un negocio; todas juntas, con el negocio base, tienen un tope del mes
 * (total-monthly-budget-eur) pasado el cual contestan la respuesta fija; y las respuestas gratis de Meta son del número,
 * así que las comparten el negocio base y sus demos. Por eso lo que gasta una demo se suma también al total de las demos
 * de su base (UsageRepository.addDemoUsage).
 */
public class QuotaPolicy {

    private final UsageRepository usage;
    private final QuotaLimits limits;
    private final CostCalculator costs;
    /** La demo por contacto; null o apagada, sin nada de lo del número de la demo. */
    private final DemoSettings demo;

    public QuotaPolicy(UsageRepository usage, QuotaLimits limits, CostCalculator costs) {
        this(usage, limits, costs, null);
    }

    public QuotaPolicy(UsageRepository usage, QuotaLimits limits, CostCalculator costs, DemoSettings demo) {
        this.usage = usage;
        this.limits = limits;
        this.costs = costs;
        this.demo = demo;
    }

    /**
     * El presupuesto es lo que le cuesta a Pablo: la IA y, solo si los paga él, los mensajes de Meta. En el número de la
     * demo, el tope de las demos juntas va antes que el presupuesto de cada una.
     */
    public QuotaDecision evaluate(Business business, ContactPseudonym contact, LocalDate day, YearMonth month) {
        int messagesToday = usage.incrementContactMessages(business.id(), contact, day);
        if (messagesToday > limits.maxMessagesPerContactPerDay()) {
            return QuotaDecision.DO_NOT_REPLY;
        }
        BusinessMonthlyUsage own = usage.businessUsage(business.id(), month);
        BigDecimal monthCost;
        if (onDemoNumber(business)) {
            NumberMonth number = numberMonth(business, own, month);
            if (number.cost(business, costs).compareTo(demo.totalMonthlyBudgetEur()) >= 0) {
                return QuotaDecision.CANNED_DEMOS_TOTAL;
            }
            monthCost = costs.pabloMonthCost(business, own, number.replies());
        } else {
            monthCost = costs.pabloMonthCost(business, own);
        }
        QuotaLimits mine = limitsFor(business);
        if (monthCost.compareTo(mine.hardCutEur()) >= 0) {
            return QuotaDecision.CANNED_BUDGET;
        }
        if (monthCost.compareTo(mine.monthlyBudgetEur()) >= 0) {
            return QuotaDecision.REPLY_SHORT;
        }
        return QuotaDecision.REPLY;
    }

    /**
     * Los límites del negocio: los de siempre, y en una demo por contacto, con su presupuesto del mes como 100 % (el aviso,
     * el modo corto y el tope duro, a los porcentajes de siempre).
     */
    public QuotaLimits limitsFor(Business business) {
        if (demo == null || !demo.isDemo(business.id())) {
            return limits;
        }
        return new QuotaLimits(limits.maxMessagesPerContactPerDay(), demo.monthlyBudgetEur(), limits.alertPercent(),
                limits.hardCutPercent());
    }

    /**
     * Suma lo gastado al mes del negocio, donde lo mira evaluate: lo de una demo por contacto, también al total de las
     * demos de su negocio base, en la misma escritura. Devuelve el total del negocio.
     */
    public BusinessMonthlyUsage spend(Business business, YearMonth month, long replies, BigDecimal aiCost) {
        if (demo != null && demo.isDemo(business.id())) {
            return usage.addDemoUsage(business.id(), demo.baseBusiness(), month, replies, aiCost);
        }
        return usage.addBusinessUsage(business.id(), month, replies, aiCost);
    }

    /**
     * Suma el coste de transcribir una nota de voz al mes del negocio, aparte del de la IA; lo de una demo por
     * contacto, también al total de las demos de su base. Devuelve el total del negocio.
     */
    public BusinessMonthlyUsage spendVoice(Business business, YearMonth month, BigDecimal voiceCost) {
        if (demo != null && demo.isDemo(business.id())) {
            return usage.addDemoVoiceCost(business.id(), demo.baseBusiness(), month, voiceCost);
        }
        return usage.addBusinessVoiceCost(business.id(), month, voiceCost);
    }

    /** Si ese negocio es una demo por contacto «demo-…». */
    public boolean isDemo(Business business) {
        return demo != null && demo.isDemo(business.id());
    }

    /** Lo que lleva el negocio en el mes para su presupuesto. */
    public BigDecimal monthCost(Business business, YearMonth month) {
        return monthCost(business, usage.businessUsage(business.id(), month), month);
    }

    /**
     * Lo que lleva el negocio en el mes para su presupuesto, con su uso ya leído (own). En el número de la demo, con las
     * respuestas gratis de Meta del número entero.
     */
    public BigDecimal monthCost(Business business, BusinessMonthlyUsage own, YearMonth month) {
        if (!onDemoNumber(business)) {
            return costs.pabloMonthCost(business, own);
        }
        return costs.pabloMonthCost(business, own, numberMonth(business, own, month).replies());
    }

    /** El tope del mes de todas las demos juntas con el negocio base; null sin demo. */
    public BigDecimal demosTotalBudget() {
        return demo == null || !demo.enabled() ? null : demo.totalMonthlyBudgetEur();
    }

    /** Lo que lleva en el mes el número de la demo entero, el negocio base y sus demos, contado con la tarifa de business. */
    public BigDecimal demosTotalCost(Business business, YearMonth month) {
        return numberMonth(business, usage.businessUsage(business.id(), month), month).cost(business, costs);
    }

    private boolean onDemoNumber(Business business) {
        return demo != null && demo.onDemoNumber(business.id());
    }

    /** El mes del número de la demo; own es el uso de business, que es el base o una de sus demos. */
    private NumberMonth numberMonth(Business business, BusinessMonthlyUsage own, YearMonth month) {
        BusinessMonthlyUsage base = business.id().equals(demo.baseBusiness())
                ? own
                : usage.businessUsage(demo.baseBusiness(), month);
        return new NumberMonth(base, usage.demosUsage(demo.baseBusiness(), month));
    }

    /** Lo del mes en el número de la demo: lo del negocio base y lo de sus demos juntas. */
    private record NumberMonth(BusinessMonthlyUsage base, BusinessMonthlyUsage demos) {

        long replies() {
            return base.replies() + demos.replies();
        }

        /**
         * Lo que le cuesta a Pablo el número entero: toda la IA y la voz y, si los paga él, los mensajes de Meta del número pasadas
         * las gratis. Con la tarifa y el pagador de business: una demo paga siempre como Pablo (DemoBusinessFromYaml),
         * igual que el negocio base de hoy, y el país es el de su ficha (por defecto, el mismo).
         */
        BigDecimal cost(Business business, CostCalculator costs) {
            return costs.pabloMonthCost(business, new BusinessMonthlyUsage(replies(), base.aiCost().add(demos.aiCost()),
                    base.voiceCost().add(demos.voiceCost())));
        }
    }
}
