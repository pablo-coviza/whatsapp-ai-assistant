package com.pablocoviza.assistant.driven.firestore;

import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.SetOptions;
import com.google.cloud.firestore.TransactionOptions;
import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.BusinessMonthlyUsage;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;

/**
 * Contadores en Firestore, compartidos por todas las instancias. Los
 * incrementos van en transacción para devolver el valor exacto con
 * concurrencia. El coste de IA se guarda en millonésimas de euro (entero) para
 * no acumular errores de coma flotante. Cada documento lleva expireAt para la
 * política de TTL de Firestore, que borra lo antiguo sin coste de código.
 *
 * <p>El total del mes de las demos por contacto de un negocio base va en la misma colección que los meses de los
 * negocios, con su misma caducidad, en el documento «&lt;base&gt;_demos_&lt;mes&gt;»: un id de negocio no lleva guiones
 * bajos, así que no se confunde con el «&lt;negocio&gt;_&lt;mes&gt;» de ninguno.
 */
public class FirestoreUsageRepository implements UsageRepository {

    static final String CONTACT_DAILY = "usage_contact_daily";
    static final String BUSINESS_MONTHLY = "usage_business_monthly";
    static final String MARKS = "usage_marks";
    static final String REPLIES = "replies";
    /** Campo nuevo: el antiguo costMicros sumaba también WhatsApp y ya no se lee. */
    static final String AI_COST_MICROS = "aiCostMicros";
    /** El coste de transcribir notas de voz, en millonésimas de euro, aparte del de la IA. */
    static final String VOICE_COST_MICROS = "voiceCostMicros";
    /** Entre el negocio base y el mes, en el id del documento del total de sus demos. */
    static final String DEMOS = "_demos_";

    private static final Duration DAILY_RETENTION = Duration.ofDays(3);
    private static final Duration MONTHLY_RETENTION = Duration.ofDays(400);
    /** Una marca con hora solo cuenta unos minutos: se borra al día. */
    private static final Duration STAMP_RETENTION = Duration.ofDays(1);
    static final String STAMPED_AT = "at";
    static final String STAMPED_BY = "by";
    private static final int MICROS_SCALE = 6;
    /** Con varios mensajes a la vez del mismo negocio, más margen que los 5 intentos por defecto. */
    private static final TransactionOptions TRANSACTION_OPTIONS =
            TransactionOptions.createReadWriteOptionsBuilder().setNumberOfAttempts(10).build();

    private final Firestore firestore;
    private final Clock clock;

    public FirestoreUsageRepository(Firestore firestore, Clock clock) {
        this.firestore = firestore;
        this.clock = clock;
    }

    @Override
    public int incrementContactMessages(BusinessId business, ContactPseudonym contact, LocalDate day) {
        DocumentReference doc = firestore.collection(CONTACT_DAILY)
                .document(business.value() + "_" + contact.value() + "_" + day);
        return Math.toIntExact(increment(doc, "messages", 1, DAILY_RETENTION));
    }

    @Override
    public BusinessMonthlyUsage addBusinessUsage(BusinessId business, YearMonth month, long replies, BigDecimal aiCost) {
        long micros = aiCost.setScale(MICROS_SCALE, RoundingMode.HALF_UP).unscaledValue().longValueExact();
        DocumentReference doc = monthly(business, month);
        return await(firestore.runTransaction(transaction -> {
            DocumentSnapshot snapshot = transaction.get(doc).get();
            long updatedReplies = longOrZero(snapshot, REPLIES) + replies;
            long updatedMicros = longOrZero(snapshot, AI_COST_MICROS) + micros;
            transaction.set(doc, Map.of(REPLIES, updatedReplies, AI_COST_MICROS, updatedMicros,
                    "expireAt", expireAt(MONTHLY_RETENTION)), SetOptions.merge());
            return new BusinessMonthlyUsage(updatedReplies, BigDecimal.valueOf(updatedMicros, MICROS_SCALE),
                    BigDecimal.valueOf(longOrZero(snapshot, VOICE_COST_MICROS), MICROS_SCALE));
        }, TRANSACTION_OPTIONS));
    }

    @Override
    public BusinessMonthlyUsage addBusinessVoiceCost(BusinessId business, YearMonth month, BigDecimal voiceCost) {
        long micros = micros(voiceCost);
        DocumentReference doc = monthly(business, month);
        return await(firestore.runTransaction(transaction -> {
            DocumentSnapshot snapshot = transaction.get(doc).get();
            long updated = longOrZero(snapshot, VOICE_COST_MICROS) + micros;
            transaction.set(doc, Map.of(VOICE_COST_MICROS, updated, "expireAt", expireAt(MONTHLY_RETENTION)),
                    SetOptions.merge());
            return new BusinessMonthlyUsage(longOrZero(snapshot, REPLIES),
                    BigDecimal.valueOf(longOrZero(snapshot, AI_COST_MICROS), MICROS_SCALE),
                    BigDecimal.valueOf(updated, MICROS_SCALE));
        }, TRANSACTION_OPTIONS));
    }

    /** Los dos documentos en una transacción, como addDemoUsage. */
    @Override
    public BusinessMonthlyUsage addDemoVoiceCost(BusinessId demo, BusinessId base, YearMonth month, BigDecimal voiceCost) {
        long micros = micros(voiceCost);
        DocumentReference doc = monthly(demo, month);
        DocumentReference demos = demosMonthly(base, month);
        return await(firestore.runTransaction(transaction -> {
            DocumentSnapshot own = transaction.get(doc).get();
            DocumentSnapshot all = transaction.get(demos).get();
            long updated = longOrZero(own, VOICE_COST_MICROS) + micros;
            Timestamp expireAt = expireAt(MONTHLY_RETENTION);
            transaction.set(doc, Map.of(VOICE_COST_MICROS, updated, "expireAt", expireAt), SetOptions.merge());
            transaction.set(demos, Map.of(VOICE_COST_MICROS, longOrZero(all, VOICE_COST_MICROS) + micros,
                    "expireAt", expireAt), SetOptions.merge());
            return new BusinessMonthlyUsage(longOrZero(own, REPLIES),
                    BigDecimal.valueOf(longOrZero(own, AI_COST_MICROS), MICROS_SCALE),
                    BigDecimal.valueOf(updated, MICROS_SCALE));
        }, TRANSACTION_OPTIONS));
    }

    private static long micros(BigDecimal amount) {
        return amount.setScale(MICROS_SCALE, RoundingMode.HALF_UP).unscaledValue().longValueExact();
    }

    @Override
    public BusinessMonthlyUsage businessUsage(BusinessId business, YearMonth month) {
        return usageIn(await(monthly(business, month).get()));
    }

    /** Los dos documentos en una transacción: el total de las demos nunca se queda sin lo de una que sí sumó. */
    @Override
    public BusinessMonthlyUsage addDemoUsage(BusinessId demo, BusinessId base, YearMonth month, long replies,
            BigDecimal aiCost) {
        long micros = aiCost.setScale(MICROS_SCALE, RoundingMode.HALF_UP).unscaledValue().longValueExact();
        DocumentReference doc = monthly(demo, month);
        DocumentReference demos = demosMonthly(base, month);
        return await(firestore.runTransaction(transaction -> {
            DocumentSnapshot own = transaction.get(doc).get();
            DocumentSnapshot all = transaction.get(demos).get();
            long updatedReplies = longOrZero(own, REPLIES) + replies;
            long updatedMicros = longOrZero(own, AI_COST_MICROS) + micros;
            Timestamp expireAt = expireAt(MONTHLY_RETENTION);
            transaction.set(doc, Map.of(REPLIES, updatedReplies, AI_COST_MICROS, updatedMicros, "expireAt", expireAt),
                    SetOptions.merge());
            transaction.set(demos, Map.of(REPLIES, longOrZero(all, REPLIES) + replies,
                    AI_COST_MICROS, longOrZero(all, AI_COST_MICROS) + micros, "expireAt", expireAt), SetOptions.merge());
            return new BusinessMonthlyUsage(updatedReplies, BigDecimal.valueOf(updatedMicros, MICROS_SCALE),
                    BigDecimal.valueOf(longOrZero(own, VOICE_COST_MICROS), MICROS_SCALE));
        }, TRANSACTION_OPTIONS));
    }

    @Override
    public BusinessMonthlyUsage demosUsage(BusinessId base, YearMonth month) {
        return usageIn(await(demosMonthly(base, month).get()));
    }

    private static BusinessMonthlyUsage usageIn(DocumentSnapshot snapshot) {
        return new BusinessMonthlyUsage(
                longOrZero(snapshot, REPLIES), BigDecimal.valueOf(longOrZero(snapshot, AI_COST_MICROS), MICROS_SCALE),
                BigDecimal.valueOf(longOrZero(snapshot, VOICE_COST_MICROS), MICROS_SCALE));
    }

    /** En la misma colección que los contadores por contacto y día, con su caducidad; el id no se confunde con ellos. */
    @Override
    public int increment(String key) {
        return Math.toIntExact(add(key, 1));
    }

    @Override
    public long add(String key, long delta) {
        DocumentReference doc = firestore.collection(CONTACT_DAILY).document("clave_" + key.replace('/', '_'));
        return increment(doc, "count", delta, DAILY_RETENTION);
    }

    @Override
    public boolean markOnce(String key) {
        return FirestoreDocuments.createIfAbsent(mark(key), Map.of("expireAt", expireAt(MONTHLY_RETENTION)));
    }

    @Override
    public boolean isMarked(String key) {
        return await(mark(key).get()).exists();
    }

    @Override
    public void unmark(String key) {
        await(mark(key).delete());
    }

    /**
     * En la misma colección que las marcas, con su hora en «at». En transacción: con dos trozos de una ráfaga a la vez,
     * solo uno ve que no hay marca vigente. Guarda milésimas: una hora más fina no volvería igual de Firestore. Cada
     * llamada firma su marca («by»): si la transacción se repite tras escribirla (la respuesta del commit se perdió),
     * reconoce la suya y no la toma por la de otro.
     */
    @Override
    public Optional<Instant> stampOnce(String key, Instant now, Instant staleBefore) {
        DocumentReference doc = mark(key);
        Instant stamp = now.truncatedTo(ChronoUnit.MILLIS);
        String by = UUID.randomUUID().toString();
        return await(firestore.runTransaction(transaction -> {
            DocumentSnapshot snapshot = transaction.get(doc).get();
            Timestamp at = snapshot.exists() ? snapshot.getTimestamp(STAMPED_AT) : null;
            if (at != null) {
                if (by.equals(snapshot.getString(STAMPED_BY))) {
                    return Optional.<Instant>empty();
                }
                Instant existing = Instant.ofEpochSecond(at.getSeconds(), at.getNanos());
                if (existing.isAfter(staleBefore)) {
                    return Optional.of(existing);
                }
            }
            transaction.set(doc, Map.of(
                    STAMPED_AT, Timestamp.ofTimeSecondsAndNanos(stamp.getEpochSecond(), stamp.getNano()),
                    STAMPED_BY, by,
                    "expireAt", expireAt(STAMP_RETENTION)));
            return Optional.<Instant>empty();
        }, TRANSACTION_OPTIONS));
    }

    private DocumentReference mark(String key) {
        return firestore.collection(MARKS).document(key.replace('/', '_'));
    }

    private DocumentReference monthly(BusinessId business, YearMonth month) {
        return firestore.collection(BUSINESS_MONTHLY).document(business.value() + "_" + month);
    }

    private DocumentReference demosMonthly(BusinessId base, YearMonth month) {
        return firestore.collection(BUSINESS_MONTHLY).document(base.value() + DEMOS + month);
    }

    private static long longOrZero(DocumentSnapshot snapshot, String field) {
        Long value = snapshot.getLong(field);
        return value == null ? 0 : value;
    }

    private long increment(DocumentReference doc, String field, long delta, Duration retention) {
        return await(firestore.runTransaction(transaction -> {
            DocumentSnapshot snapshot = transaction.get(doc).get();
            long updated = longOrZero(snapshot, field) + delta;
            transaction.set(doc, Map.of(field, updated, "expireAt", expireAt(retention)), SetOptions.merge());
            return updated;
        }, TRANSACTION_OPTIONS));
    }

    private Timestamp expireAt(Duration retention) {
        return Timestamp.ofTimeSecondsAndNanos(clock.instant().plus(retention).getEpochSecond(), 0);
    }

    static <T> T await(com.google.api.core.ApiFuture<T> future) {
        try {
            return future.get();
        } catch (ExecutionException e) {
            throw new FirestoreAccessException("Error en Firestore", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FirestoreAccessException("Interrumpido esperando a Firestore", e);
        }
    }
}
