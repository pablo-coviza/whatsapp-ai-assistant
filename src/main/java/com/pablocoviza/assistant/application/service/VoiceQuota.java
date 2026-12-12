package com.pablocoviza.assistant.application.service;

import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.application.settings.VoiceSettings;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaCrossed;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaKind;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaUnit;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessMonthlyUsage;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Los topes y el coste de las notas de voz (docs/voz/03-diseno.md, 3.13).
 *
 * <ul>
 *   <li>El tope mensual de voz del negocio (3 €; una demo, 0,50 €): se mira antes de admitir una nota y el coste se
 *       suma después, sin reserva. Puede pasarse por las notas que estén en vuelo.</li>
 *   <li>El tope del contacto (10 minutos al día), con reserva: antes de descargar se suman 60 s a su contador, de forma
 *       atómica, y si el total pasa del tope se devuelven. Al acabar se ajusta a lo que duró. Así muchos audios a la vez
 *       no se cuelan.</li>
 *   <li>En una demo, además, 10 notas al día entre todos sus contactos, con la misma reserva.</li>
 * </ul>
 *
 * <p>Si el almacén falla al reservar, la nota no se admite. Si falla al ajustar, el cliente se atiende igual: la
 * reserva se queda como está (cuenta de más, nunca de menos) y el coste que no llegó a sumarse queda marcado y se
 * sigue contando en esta instancia. admit, stillOpen, release y los dos ajustes no lanzan.
 */
public class VoiceQuota {

    private static final Logger log = LoggerFactory.getLogger(VoiceQuota.class);

    private final VoiceSettings.Limits limits;
    private final UsageRepository usage;
    private final QuotaPolicy quotas;
    private final CostCalculator costs;
    private final BudgetNotices notices;
    private final AttentionTelemetry telemetry;
    private final Clock clock;
    /**
     * El coste de voz que no se pudo sumar al mes, por negocio y mes: esta instancia lo sigue contando para el tope y lo
     * suma con el siguiente coste que sí entre. Sin esto, con el almacén fallando al escribir, el tope mensual se
     * quedaría ciego (revisión del 12/11/2026). Es de la instancia: si se reinicia, lo pendiente se pierde.
     */
    private final Map<String, BigDecimal> owed = new ConcurrentHashMap<>();

    public VoiceQuota(VoiceSettings.Limits limits, UsageRepository usage, QuotaPolicy quotas, CostCalculator costs,
            BudgetNotices notices, AttentionTelemetry telemetry, Clock clock) {
        this.limits = limits;
        this.usage = usage;
        this.quotas = quotas;
        this.costs = costs;
        this.notices = notices;
        this.telemetry = telemetry;
        this.clock = clock;
    }

    /** Si la nota se puede descargar y transcribir. */
    public sealed interface Admission {

        record Reserved(Reservation reservation) implements Admission {
        }

        record Denied(Denial why) implements Admission {
        }
    }

    /**
     * TOPE_MES: el negocio ha pasado su tope mensual de voz. TOPE_CONTACTO: el contacto, sus minutos del día.
     * TOPE_DEMO: la demo, sus notas del día. SIN_RESERVA: el almacén no responde y no se puede reservar.
     */
    public enum Denial { TOPE_MES, TOPE_CONTACTO, TOPE_DEMO, SIN_RESERVA }

    /** Lo reservado para una nota: hay que soltarlo (release) o ajustarlo (settle, settleUnanswered), una vez. */
    public record Reservation(Business business, YearMonth month, String contactKey, String demoKey, boolean demo) {
    }

    /**
     * Lo que ha costado una nota, en micro-dólares, para sus eventos. notAdded: no se pudo sumar al mes del negocio.
     */
    public record Charge(BigDecimal usdMicros, boolean notAdded) {

        public static final Charge NONE = new Charge(BigDecimal.ZERO, false);
    }

    /**
     * Mira el tope mensual de voz y reserva los segundos del contacto y, en una demo, una de sus notas del día.
     * demo: el negocio es una demo por contacto.
     */
    public Admission admit(Business business, ContactPseudonym contact, boolean demo) {
        LocalDate today = LocalDate.now(clock);
        YearMonth month = YearMonth.from(today);
        Optional<Denial> closed = monthClosed(business, month, demo);
        if (closed.isPresent()) {
            return new Admission.Denied(closed.get());
        }
        String contactKey = contactKey(business, contact, today);
        String demoKey = demo ? "voz-demo:%s:%s".formatted(business.id().value(), today) : null;
        boolean contactReserved = false;
        boolean demoReserved = false;
        try {
            long seconds = usage.add(contactKey, limits.reservationSeconds());
            contactReserved = true;
            if (seconds > limits.contactSecondsPerDay()) {
                giveBack(contactKey, limits.reservationSeconds());
                return new Admission.Denied(Denial.TOPE_CONTACTO);
            }
            if (demo) {
                long notes = usage.add(demoKey, 1);
                demoReserved = true;
                if (notes > limits.demoNotesPerDay()) {
                    giveBack(demoKey, 1);
                    giveBack(contactKey, limits.reservationSeconds());
                    demoNotesCrossed(business, today, notes);
                    return new Admission.Denied(Denial.TOPE_DEMO);
                }
            }
            return new Admission.Reserved(new Reservation(business, month, contactKey, demoKey, demo));
        } catch (RuntimeException e) {
            log.warn("No se pudo reservar el audio de un contacto: {}", SafeErrors.describe(e));
            if (demoReserved) {
                giveBack(demoKey, 1);
            }
            if (contactReserved) {
                giveBack(contactKey, limits.reservationSeconds());
            }
            return new Admission.Denied(Denial.SIN_RESERVA);
        }
    }

    /**
     * Con la reserva hecha y el turno ya cogido, si el tope mensual de voz sigue abierto: vacío si lo está. Entre la
     * reserva y el turno pueden pasar segundos, y otras notas pueden haberlo cruzado: así solo se pasan las que ya se
     * están descargando o transcribiendo.
     */
    public Optional<Denial> stillOpen(Reservation reservation) {
        return monthClosed(reservation.business(), reservation.month(), reservation.demo());
    }

    /**
     * TOPE_MES si el negocio ha pasado su tope mensual de voz, contando lo que esta instancia no pudo sumar;
     * SIN_RESERVA si no se puede leer (se cierra); vacío si puede seguir. Al cerrarse por el tope se vuelve a intentar
     * el aviso, por si no pudo salir cuando se cruzó: sale una sola vez.
     */
    private Optional<Denial> monthClosed(Business business, YearMonth month, boolean demo) {
        BigDecimal spent;
        try {
            spent = usage.businessUsage(business.id(), month).voiceCost();
        } catch (RuntimeException e) {
            log.warn("No se pudo leer el gasto de voz del mes: {}", SafeErrors.describe(e));
            return Optional.of(Denial.SIN_RESERVA);
        }
        BigDecimal total = spent.add(owed.getOrDefault(owedKey(business, month), BigDecimal.ZERO));
        if (total.compareTo(monthlyBudget(demo)) < 0) {
            return Optional.empty();
        }
        notifySpend(business, month, total, demo);
        return Optional.of(Denial.TOPE_MES);
    }

    /** La nota no llegó a transcribirse (descarga fallida, demasiado larga, error claro): la reserva vuelve entera. */
    public void release(Reservation reservation) {
        giveBack(reservation.contactKey(), limits.reservationSeconds());
        if (reservation.demoKey() != null) {
            giveBack(reservation.demoKey(), 1);
        }
    }

    /**
     * La nota se transcribió. El contador del contacto se ajusta al mayor de los segundos facturados y la duración
     * leída del fichero, que la escribe quien lo manda y puede mentir a la baja. Al mes se suman los segundos
     * facturados y 60 s por cada intento anterior que se quedó sin respuesta (unansweredAttempts), que puede haberse
     * cobrado.
     */
    public Charge settle(Reservation reservation, int billedSeconds, Duration duration, int unansweredAttempts) {
        long read = duration == null ? 0 : (duration.toMillis() + 999) / 1000;
        long used = Math.max(Math.max(0, billedSeconds), read);
        try {
            usage.add(reservation.contactKey(), used - limits.reservationSeconds());
        } catch (RuntimeException e) {
            log.warn("No se pudo ajustar el audio de un contacto: {}", SafeErrors.describe(e));
        }
        return charge(reservation, Math.max(0, billedSeconds) + unanswered(unansweredAttempts));
    }

    /**
     * La transcripción no salió, pero alguna llamada se quedó sin respuesta y puede haberse cobrado: se cuentan 60 s por
     * cada una, y la reserva del contacto se queda en sus 60 s.
     */
    public Charge settleUnanswered(Reservation reservation, int unansweredAttempts) {
        return charge(reservation, unanswered(unansweredAttempts));
    }

    /** Los segundos de audio que lleva el contacto hoy, con lo que tenga reservado. Lee del almacén: puede lanzar. */
    public long contactSeconds(Business business, ContactPseudonym contact) {
        return usage.add(contactKey(business, contact, LocalDate.now(clock)), 0);
    }

    /** El tope de audio del contacto, en segundos. */
    public int contactSecondsPerDay() {
        return limits.contactSecondsPerDay();
    }

    private long unanswered(int attempts) {
        return (long) Math.max(0, attempts) * limits.reservationSeconds();
    }

    private Charge charge(Reservation reservation, long seconds) {
        if (seconds <= 0) {
            return Charge.NONE;
        }
        BigDecimal usdMicros = costs.voiceCostMicroUsd(seconds);
        BigDecimal cost = costs.voiceCost(seconds);
        String key = owedKey(reservation.business(), reservation.month());
        // Lo que quedó pendiente de otras notas se intenta sumar con esta.
        BigDecimal pending = owed.remove(key);
        BigDecimal toAdd = pending == null ? cost : cost.add(pending);
        BusinessMonthlyUsage total;
        try {
            total = quotas.spendVoice(reservation.business(), reservation.month(), toAdd);
        } catch (RuntimeException e) {
            log.warn("No se pudo sumar el coste de una nota de voz al mes: {}", SafeErrors.describe(e));
            owed.merge(key, toAdd, BigDecimal::add);
            return new Charge(usdMicros, true);
        }
        notifySpend(reservation.business(), reservation.month(), total.voiceCost(), reservation.demo());
        return new Charge(usdMicros, false);
    }

    /** Los avisos del tope de voz. Son un refuerzo: si fallan, ni el cliente ni el coste se enteran. */
    private void notifySpend(Business business, YearMonth month, BigDecimal total, boolean demo) {
        try {
            notices.afterVoiceSpend(business, monthlyBudget(demo), limits.alertPercent(), month, total, !demo);
        } catch (RuntimeException e) {
            log.warn("No se pudo avisar del tope de voz: {}", SafeErrors.describe(e));
        }
    }

    private static String owedKey(Business business, YearMonth month) {
        return business.id().value() + ":" + month;
    }

    private BigDecimal monthlyBudget(boolean demo) {
        return demo ? limits.demoMonthlyBudgetEur() : limits.monthlyBudgetEur();
    }

    /** Devuelve lo reservado. Si falla, el contador cuenta de más hasta mañana: nunca de menos. */
    private void giveBack(String key, long amount) {
        try {
            usage.add(key, -amount);
        } catch (RuntimeException e) {
            log.warn("No se pudo devolver una reserva de audio: {}", SafeErrors.describe(e));
        }
    }

    /** El evento de las notas de una demo, una vez al día. No hay a quién avisar: una demo no tiene negocio detrás. */
    private void demoNotesCrossed(Business business, LocalDate today, long notes) {
        try {
            if (usage.markOnce("voz-demo-tope:%s:%s".formatted(business.id().value(), today))) {
                telemetry.record(new QuotaCrossed(business.id(), null, QuotaKind.NOTAS_DEMO, BigDecimal.valueOf(notes),
                        BigDecimal.valueOf(limits.demoNotesPerDay()), QuotaUnit.NOTAS));
            }
        } catch (RuntimeException e) {
            log.warn("No se pudo apuntar el tope de notas de una demo: {}", SafeErrors.describe(e));
        }
    }

    private static String contactKey(Business business, ContactPseudonym contact, LocalDate day) {
        return "voz-contacto:%s:%s:%s".formatted(business.id().value(), contact.value(), day);
    }
}
