package com.pablocoviza.assistant.application.service;

import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.port.out.BusinessNotifier;
import com.pablocoviza.assistant.application.port.out.OperatorNotifier;
import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.application.settings.QuotaLimits;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaCrossed;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaKind;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaUnit;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessNotice;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.OperatorNotice;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.function.Supplier;

/**
 * Los avisos del presupuesto del mes de un negocio. Van por su id, sea WhatsApp o su chat de la web quien gaste: un
 * negocio con los dos tiene un solo presupuesto y recibe cada aviso una vez al mes, lo cruce el canal que lo cruce.
 */
public class BudgetNotices {

    private final UsageRepository usage;
    private final CostCalculator costs;
    private final BusinessNotifier businessNotifier;
    private final OperatorNotifier operatorNotifier;
    private final AttentionTelemetry telemetry;

    public BudgetNotices(UsageRepository usage, CostCalculator costs, BusinessNotifier businessNotifier,
            OperatorNotifier operatorNotifier, AttentionTelemetry telemetry) {
        this.usage = usage;
        this.costs = costs;
        this.businessNotifier = businessNotifier;
        this.operatorNotifier = operatorNotifier;
        this.telemetry = telemetry;
    }

    /** Tras sumar un gasto: el aviso del alertPercent y el del 100 %, una vez al mes cada uno. total: el del mes. */
    public void afterSpend(Business business, QuotaLimits limits, YearMonth month, BigDecimal total) {
        BigDecimal budget = limits.monthlyBudgetEur();
        BigDecimal alertAt = budget.multiply(BigDecimal.valueOf(limits.alertPercent())).divide(BigDecimal.valueOf(100));
        String prefix = "budget:%s:%s:".formatted(business.id().value(), month);
        if (total.compareTo(budget) >= 0) {
            // Pasado el 100 %, el aviso intermedio ya no tiene sentido, pero el umbral sí se ha cruzado.
            if (usage.markOnce(prefix + limits.alertPercent())) {
                record(business, QuotaKind.PRESUPUESTO_80, total, alertAt);
            }
            if (usage.markOnce(prefix + "100")) {
                // Pasado también el tope duro, el aviso que vale es el de corte, no el de modo corto.
                if (total.compareTo(limits.hardCutEur()) < 0) {
                    operatorNotifier.notify(OperatorNotice.budget(business, "Presupuesto variable del mes agotado ("
                            + total + " € de " + budget + " €). El asistente contesta en modo corto."));
                }
                record(business, QuotaKind.PRESUPUESTO_100, total, budget);
            }
        } else if (total.compareTo(alertAt) >= 0 && usage.markOnce(prefix + limits.alertPercent())) {
            operatorNotifier.notify(OperatorNotice.budget(business, "El negocio lleva " + total + " € de " + budget
                    + " € de presupuesto variable este mes."));
            record(business, QuotaKind.PRESUPUESTO_80, total, alertAt);
        }
    }

    /**
     * El corte, una vez al mes por negocio: aviso al operador, el evento cuota y, si toBusiness, al negocio. contact:
     * quien lo cruzó por WhatsApp; null si fue por la web.
     */
    public void cut(Business business, QuotaLimits limits, ContactPseudonym contact, YearMonth month,
            boolean toBusiness) {
        cut(business, limits, contact, month, toBusiness,
                () -> costs.pabloMonthCost(business, usage.businessUsage(business.id(), month)));
    }

    /**
     * El mismo corte con lo que lleva el negocio en el mes dicho por quien lo corta (monthCost, que solo se pide la vez
     * que se avisa): en el número de la demo cuenta las respuestas gratis de Meta del número entero (QuotaPolicy).
     */
    public void cut(Business business, QuotaLimits limits, ContactPseudonym contact, YearMonth month,
            boolean toBusiness, Supplier<BigDecimal> monthCost) {
        if (usage.markOnce("budget:%s:%s:corte".formatted(business.id().value(), month))) {
            BigDecimal total = monthCost.get();
            if (toBusiness) {
                businessNotifier.notify(business, new BusinessNotice.BudgetCut(contact));
            }
            operatorNotifier.notify(OperatorNotice.budget(business, "Tope duro del presupuesto alcanzado (" + total
                    + " € de " + limits.hardCutEur() + " €). El asistente contesta con la respuesta fija hasta el día 1."));
            record(business, QuotaKind.PRESUPUESTO_CORTE, total, limits.hardCutEur());
        }
    }

    /**
     * El tope del mes de todas las demos por contacto juntas con el negocio base (docs/demo-por-contacto.md), una vez al
     * mes por número: el aviso a Pablo y el evento cuota de corte, con el negocio base. A nadie más: las demos no tienen
     * correo y el negocio base es la demo de Pablo. total: lo que lleva el número, que solo se pide la vez que se avisa.
     */
    public void demosCut(Business base, YearMonth month, BigDecimal threshold, Supplier<BigDecimal> total) {
        if (usage.markOnce("budget-demos:%s:%s:corte".formatted(base.id().value(), month))) {
            BigDecimal spent = total.get();
            operatorNotifier.notify(OperatorNotice.budget(base, "Tope del mes de las demos alcanzado (" + spent + " € de "
                    + threshold + " € entre todas, con " + base.name() + "). Las demos y " + base.name()
                    + " contestan con la respuesta fija hasta el día 1."));
            record(base, QuotaKind.PRESUPUESTO_CORTE, spent, threshold);
        }
    }

    /**
     * Tras sumar el coste de una nota de voz (docs/voz/03-diseno.md, 3.13): al alertPercent del tope mensual de voz se
     * avisa a Pablo; al pasarlo, a Pablo y, si toBusiness (una demo no tiene negocio detrás), al negocio. Una vez al mes
     * cada uno. total: lo que lleva el negocio en voz en el mes.
     */
    public void afterVoiceSpend(Business business, BigDecimal budget, int alertPercent, YearMonth month, BigDecimal total,
            boolean toBusiness) {
        BigDecimal alertAt = budget.multiply(BigDecimal.valueOf(alertPercent)).divide(BigDecimal.valueOf(100));
        String prefix = "budget-voz:%s:%s:".formatted(business.id().value(), month);
        if (total.compareTo(budget) >= 0) {
            if (usage.markOnce(prefix + "aviso")) {
                record(business, QuotaKind.VOZ_80, total, alertAt);
            }
            if (usage.markOnce(prefix + "100")) {
                if (toBusiness) {
                    businessNotifier.notify(business, new BusinessNotice.VoiceBudgetCut());
                }
                operatorNotifier.notify(OperatorNotice.budget(business, "Tope de voz del mes alcanzado (" + total + " € de "
                        + budget + " €). El asistente ya no escucha notas de voz hasta el día 1; a lo escrito sigue"
                        + " contestando."));
                record(business, QuotaKind.VOZ_100, total, budget);
            }
        } else if (total.compareTo(alertAt) >= 0 && usage.markOnce(prefix + "aviso")) {
            operatorNotifier.notify(OperatorNotice.budget(business, "El negocio lleva " + total + " € de " + budget
                    + " € del tope de voz de este mes."));
            record(business, QuotaKind.VOZ_80, total, alertAt);
        }
    }

    private void record(Business business, QuotaKind kind, BigDecimal total, BigDecimal threshold) {
        telemetry.record(new QuotaCrossed(business.id(), null, kind, total, threshold, QuotaUnit.EUR));
    }
}
