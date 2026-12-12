package com.pablocoviza.assistant.support;

import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.port.out.BusinessNotifier;
import com.pablocoviza.assistant.application.port.out.OperatorNotifier;
import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.application.service.BudgetNotices;
import com.pablocoviza.assistant.application.service.CostCalculator;
import com.pablocoviza.assistant.application.service.QuotaPolicy;
import com.pablocoviza.assistant.application.service.VoiceQuota;
import com.pablocoviza.assistant.application.settings.MetaRates;
import com.pablocoviza.assistant.application.settings.Pricing;
import com.pablocoviza.assistant.application.settings.QuotaLimits;
import com.pablocoviza.assistant.application.settings.VoiceSettings;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.Map;

/** Los topes de voz para los tests: los de verdad, sobre el almacén de uso del test. */
public final class TestVoice {

    private TestVoice() {
    }

    /** Con los límites por defecto y sin avisos: para los tests que no miran los topes. */
    public static VoiceQuota quota(UsageRepository usage, AttentionTelemetry telemetry, Clock clock) {
        return quota(VoiceSettings.Limits.DEFAULT, usage, (business, notice) -> { }, notice -> { }, telemetry, clock);
    }

    /** Con el precio de la voz de Chirp 3 y el cambio a 0,90: 15 s son 4.000 µ$ y 0,0036 €. */
    public static VoiceQuota quota(VoiceSettings.Limits limits, UsageRepository usage, BusinessNotifier businessNotifier,
            OperatorNotifier operatorNotifier, AttentionTelemetry telemetry, Clock clock) {
        CostCalculator costs = new CostCalculator(new Pricing(Map.of(), new BigDecimal("0.90"),
                Map.of("ES", new MetaRates(MetaRates.Currency.EUR, new BigDecimal("0.0166"), new BigDecimal("0.0166"),
                        new BigDecimal("0.0585"))), 1000));
        return new VoiceQuota(limits, usage, new QuotaPolicy(usage, new QuotaLimits(30, new BigDecimal("30"), 80), costs),
                costs, new BudgetNotices(usage, costs, businessNotifier, operatorNotifier, telemetry), telemetry, clock);
    }
}
