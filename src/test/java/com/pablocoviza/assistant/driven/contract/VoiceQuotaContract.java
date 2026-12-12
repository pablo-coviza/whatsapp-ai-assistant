package com.pablocoviza.assistant.driven.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.application.service.BudgetNotices;
import com.pablocoviza.assistant.application.service.CostCalculator;
import com.pablocoviza.assistant.application.service.QuotaPolicy;
import com.pablocoviza.assistant.application.service.VoiceQuota;
import com.pablocoviza.assistant.application.settings.MetaRates;
import com.pablocoviza.assistant.application.settings.Pricing;
import com.pablocoviza.assistant.application.settings.QuotaLimits;
import com.pablocoviza.assistant.application.settings.VoiceSettings;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * Los topes de voz contra un almacén de verdad, con muchos audios a la vez (docs/voz/03-diseno.md, 3.13): la reserva
 * es atómica, así que mandar veinte audios de golpe no se salta ni los 10 minutos del contacto ni las 10 notas de una
 * demo. Corre contra el almacén en memoria y contra el emulador de Firestore.
 */
public abstract class VoiceQuotaContract {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-12T10:00:00Z"), ZoneId.of("Europe/Madrid"));

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);
    private final Business business = new Business(new BusinessId("voz-" + suffix), "Estudio Nora", "1",
            "Eres el asistente.", "Espera.");
    private final Business demo = new Business(new BusinessId("demo-voz-" + suffix), "Peluquería Lola", "1",
            "Eres el asistente.", "Espera.");

    protected abstract UsageRepository repository();

    @Test
    void veinteAudiosALaVezDelMismoContactoNoPasanDeDiezMinutos() throws Exception {
        UsageRepository repository = repository();
        VoiceQuota quota = quota(repository);
        ContactPseudonym contact = new ContactPseudonym("seudonimoContacto01");

        List<VoiceQuota.Admission> admissions = runConcurrently(20, () -> quota.admit(business, contact, false));

        assertThat(admissions).filteredOn(VoiceQuota.Admission.Reserved.class::isInstance)
                .as("diez reservas de 60 s son los 10 minutos").hasSize(10);
        assertThat(admissions).filteredOn(VoiceQuota.Admission.Denied.class::isInstance)
                .allMatch(denied -> ((VoiceQuota.Admission.Denied) denied).why() == VoiceQuota.Denial.TOPE_CONTACTO);
        assertThat(quota.contactSeconds(business, contact)).as("las que no entraron devolvieron su reserva").isEqualTo(600);
    }

    @Test
    void veinteNotasALaVezEnUnaDemoNoPasanDeDiez() throws Exception {
        UsageRepository repository = repository();
        VoiceQuota quota = quota(repository);
        AtomicInteger next = new AtomicInteger();

        List<VoiceQuota.Admission> admissions = runConcurrently(20, () -> quota.admit(demo,
                new ContactPseudonym("seudonimoDeDemo%02d".formatted(next.incrementAndGet())), true));

        assertThat(admissions).filteredOn(VoiceQuota.Admission.Reserved.class::isInstance).hasSize(10);
        assertThat(admissions).filteredOn(VoiceQuota.Admission.Denied.class::isInstance)
                .allMatch(denied -> ((VoiceQuota.Admission.Denied) denied).why() == VoiceQuota.Denial.TOPE_DEMO);
        long reserved = IntStream.rangeClosed(1, 20)
                .mapToLong(i -> quota.contactSeconds(demo, new ContactPseudonym("seudonimoDeDemo%02d".formatted(i)))).sum();
        assertThat(reserved).as("quien no entró por el tope de la demo recuperó sus segundos").isEqualTo(600);
    }

    private static VoiceQuota quota(UsageRepository repository) {
        CostCalculator costs = new CostCalculator(new Pricing(Map.of(), new BigDecimal("0.90"),
                Map.of("ES", new MetaRates(MetaRates.Currency.EUR, new BigDecimal("0.0166"), new BigDecimal("0.0166"),
                        new BigDecimal("0.0585"))), 1000));
        QuotaLimits limits = new QuotaLimits(30, new BigDecimal("10"), 80);
        return new VoiceQuota(VoiceSettings.Limits.DEFAULT, repository, new QuotaPolicy(repository, limits, costs), costs,
                new BudgetNotices(repository, costs, (b, notice) -> { }, notice -> { }, event -> { }), event -> { }, CLOCK);
    }

    private static <T> List<T> runConcurrently(int calls, Callable<T> task) throws Exception {
        try (ExecutorService executor = Executors.newFixedThreadPool(8)) {
            List<Future<T>> futures = IntStream.range(0, calls).mapToObj(i -> executor.submit(task)).toList();
            List<T> results = new java.util.ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get());
            }
            return results;
        }
    }
}
