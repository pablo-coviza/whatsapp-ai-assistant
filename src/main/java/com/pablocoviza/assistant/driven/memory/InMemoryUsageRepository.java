package com.pablocoviza.assistant.driven.memory;

import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.BusinessMonthlyUsage;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Contadores en memoria. Válido con UNA sola instancia: con varias, cada una
 * contaría por su cuenta y las cuotas no se cumplirían. En producción va un
 * almacén compartido (Firestore o Memorystore).
 */
public class InMemoryUsageRepository implements UsageRepository {

    private final Map<String, Integer> contactMessages = new ConcurrentHashMap<>();
    private final Map<String, BusinessMonthlyUsage> businessUsage = new ConcurrentHashMap<>();
    /** El total del mes de las demos por contacto de cada negocio base. */
    private final Map<String, BusinessMonthlyUsage> demosUsage = new ConcurrentHashMap<>();
    private final Map<String, Long> counters = new ConcurrentHashMap<>();
    private final Set<String> marks = ConcurrentHashMap.newKeySet();
    /** Las marcas con hora (stampOnce). */
    private final Map<String, Instant> stamps = new ConcurrentHashMap<>();

    @Override
    public int incrementContactMessages(BusinessId business, ContactPseudonym contact, LocalDate day) {
        return contactMessages.merge(business.value() + ":" + contact.value() + ":" + day, 1, Integer::sum);
    }

    @Override
    public BusinessMonthlyUsage addBusinessUsage(BusinessId business, YearMonth month, long replies, BigDecimal aiCost) {
        return businessUsage.merge(business.value() + ":" + month, new BusinessMonthlyUsage(replies, aiCost),
                InMemoryUsageRepository::sum);
    }

    @Override
    public BusinessMonthlyUsage businessUsage(BusinessId business, YearMonth month) {
        return businessUsage.getOrDefault(business.value() + ":" + month, BusinessMonthlyUsage.NONE);
    }

    /** Dos sumas, atómica cada una: con una sola instancia, basta. */
    @Override
    public BusinessMonthlyUsage addDemoUsage(BusinessId demo, BusinessId base, YearMonth month, long replies,
            BigDecimal aiCost) {
        demosUsage.merge(base.value() + ":" + month, new BusinessMonthlyUsage(replies, aiCost), InMemoryUsageRepository::sum);
        return addBusinessUsage(demo, month, replies, aiCost);
    }

    @Override
    public BusinessMonthlyUsage demosUsage(BusinessId base, YearMonth month) {
        return demosUsage.getOrDefault(base.value() + ":" + month, BusinessMonthlyUsage.NONE);
    }

    @Override
    public BusinessMonthlyUsage addBusinessVoiceCost(BusinessId business, YearMonth month, BigDecimal voiceCost) {
        return businessUsage.merge(business.value() + ":" + month, new BusinessMonthlyUsage(0, BigDecimal.ZERO, voiceCost),
                InMemoryUsageRepository::sum);
    }

    @Override
    public BusinessMonthlyUsage addDemoVoiceCost(BusinessId demo, BusinessId base, YearMonth month, BigDecimal voiceCost) {
        demosUsage.merge(base.value() + ":" + month, new BusinessMonthlyUsage(0, BigDecimal.ZERO, voiceCost),
                InMemoryUsageRepository::sum);
        return addBusinessVoiceCost(demo, month, voiceCost);
    }

    private static BusinessMonthlyUsage sum(BusinessMonthlyUsage a, BusinessMonthlyUsage b) {
        return new BusinessMonthlyUsage(a.replies() + b.replies(), a.aiCost().add(b.aiCost()),
                a.voiceCost().add(b.voiceCost()));
    }

    @Override
    public int increment(String key) {
        return Math.toIntExact(add(key, 1));
    }

    @Override
    public long add(String key, long delta) {
        return counters.merge(key, delta, Long::sum);
    }

    @Override
    public boolean markOnce(String key) {
        return marks.add(key);
    }

    @Override
    public boolean isMarked(String key) {
        return marks.contains(key);
    }

    @Override
    public void unmark(String key) {
        marks.remove(key);
        stamps.remove(key);
    }

    @Override
    public Optional<Instant> stampOnce(String key, Instant now, Instant staleBefore) {
        AtomicReference<Instant> current = new AtomicReference<>();
        stamps.compute(key, (k, existing) -> {
            if (existing != null && existing.isAfter(staleBefore)) {
                current.set(existing);
                return existing;
            }
            return now;
        });
        return Optional.ofNullable(current.get());
    }
}
