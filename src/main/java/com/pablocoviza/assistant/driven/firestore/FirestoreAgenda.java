package com.pablocoviza.assistant.driven.firestore;

import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Transaction;
import com.google.cloud.firestore.TransactionOptions;
import com.pablocoviza.assistant.application.port.out.AgendaPort;
import com.pablocoviza.assistant.application.service.TextCipher;
import com.pablocoviza.assistant.domain.agenda.AgendaCustomer;
import com.pablocoviza.assistant.domain.agenda.AgendaRetention;
import com.pablocoviza.assistant.domain.agenda.AgendaSettings;
import com.pablocoviza.assistant.domain.agenda.Appointment;
import com.pablocoviza.assistant.domain.agenda.AppointmentContact;
import com.pablocoviza.assistant.domain.agenda.BusyInterval;
import com.pablocoviza.assistant.domain.agenda.Interval;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import com.pablocoviza.assistant.domain.agenda.AgendaBlock;
import com.pablocoviza.assistant.domain.agenda.ListedAppointment;
import com.pablocoviza.assistant.domain.model.ExcludedContact;

/**
 * La agenda de pruebas (docs/agenda-citas.md, 4.2), solo para staging: la app no arranca con ella en
 * producción. Dos colecciones:
 * <ul>
 *   <li>agenda_appointments: una cita por documento, con id la clave de la propuesta que la creó. Del
 *       cliente, solo el seudónimo: el teléfono que llega en AgendaCustomer no se guarda nunca.</li>
 *   <li>agenda_days: por profesional y día UTC, la lista de citas activas (id, inicio y fin). Es lo que hace
 *       barata la escritura sin solapes: cada operación lee los días que toca, comprueba y escribe la cita y
 *       los días en la misma transacción. Dos reservas del mismo día chocan en ese documento y Firestore
 *       reintenta la que pierde, que ya ve la otra. Una cita que cruzara la medianoche UTC va en los dos.</li>
 * </ul>
 * Caducidad (expireAt): la cita, 7 días después de acabar; el día, 7 días después de acabar ese día. El TTL
 * solo limpia: las horas se comparan siempre en código.
 */
public class FirestoreAgenda implements AgendaPort {

    static final String APPOINTMENTS = "agenda_appointments";
    static final String DAYS = "agenda_days";
    /** Los bloqueos del panel (docs/panel-negocio.md): caducan como las citas, con la retención del negocio. */
    static final String BLOCKS = "agenda_blocks";
    static final Duration RETENTION = AgendaSettings.DEFAULT_RETENTION;
    private static final String LIST = "appointments";
    private static final String PHONE = "phone";
    private static final String CREATED_AT = "createdAt";
    /** Con varias reservas a la vez el mismo día, más margen que los 5 intentos por defecto. */
    private static final TransactionOptions TRANSACTION_OPTIONS =
            TransactionOptions.createReadWriteOptionsBuilder().setNumberOfAttempts(20).build();

    /** Etiqueta de la clave con la que se cifra el teléfono de cada cita (derivada de la de mensajes). */
    public static final String PHONE_LABEL = "agenda";

    private final Firestore firestore;
    private final AgendaRetention retention;
    private final TextCipher phoneCipher;
    private final Clock clock;

    public FirestoreAgenda(Firestore firestore) {
        this(firestore, AgendaRetention.DEFAULT);
    }

    /** retention: cuánto se guarda cada cita después de acabar, según el negocio (su ficha). Sin cifrador: sin teléfono. */
    public FirestoreAgenda(Firestore firestore, AgendaRetention retention) {
        this(firestore, retention, null, Clock.systemUTC());
    }

    /**
     * phoneCipher: con qué se cifra el teléfono del cliente en cada cita (docs/recordatorios.md); null, no se guarda
     * y la cita no se recuerda. clock: para apuntar cuándo se pide cada cita.
     */
    public FirestoreAgenda(Firestore firestore, AgendaRetention retention, TextCipher phoneCipher, Clock clock) {
        this.firestore = firestore;
        this.retention = retention;
        this.phoneCipher = phoneCipher;
        this.clock = clock;
    }

    @Override
    public List<BusyInterval> busy(BusinessId business, String professional, Interval span) {
        List<DocumentReference> days = dayRefs(business, professional, span);
        Map<String, BusyInterval> busy = new LinkedHashMap<>();
        for (DocumentSnapshot day : await(firestore.getAll(days.toArray(DocumentReference[]::new)))) {
            for (Entry entry : entries(day)) {
                if (entry.interval().overlaps(span)) {
                    busy.putIfAbsent(entry.id(), new BusyInterval(entry.id(), entry.interval()));
                }
            }
        }
        return List.copyOf(busy.values());
    }

    /** Por el seudónimo del dueño: un índice de un solo campo, que Firestore crea solo. */
    @Override
    public List<Appointment> upcoming(BusinessId business, AgendaCustomer customer, Instant from) {
        List<Appointment> result = new ArrayList<>();
        for (DocumentSnapshot doc : await(firestore.collection(APPOINTMENTS)
                .whereEqualTo("owner", customer.pseudonym().value()).get()).getDocuments()) {
            Appointment a = appointment(doc);
            if (a.active() && a.byAssistant() && a.business().equals(business) && a.interval().start().isAfter(from)) {
                result.add(a);
            }
        }
        result.sort(Comparator.comparing((Appointment a) -> a.interval().start()));
        return result;
    }

    @Override
    public Optional<Appointment> find(BusinessId business, String appointmentId) {
        DocumentSnapshot doc = await(appointmentRef(appointmentId).get());
        return doc.exists() ? Optional.of(appointment(doc)).filter(a -> a.business().equals(business)) : Optional.empty();
    }

    @Override
    public BookResult book(String key, BusinessId business, String professional, String service, Interval interval,
            AgendaCustomer customer) {
        DocumentReference ref = appointmentRef(key);
        List<DocumentReference> days = dayRefs(business, professional, interval);
        return transaction(tx -> {
            DocumentSnapshot existing = tx.get(ref).get();
            List<DocumentSnapshot> daySnapshots = tx.getAll(days.toArray(DocumentReference[]::new)).get();
            if (existing.exists()) {
                Appointment a = appointment(existing);
                if (!a.business().equals(business) || !a.owner().equals(customer.pseudonym())) {
                    throw new IllegalStateException("Clave de reserva repetida con otro negocio o cliente");
                }
                return new BookResult.Booked(a);
            }
            if (overlaps(daySnapshots, interval, null)) {
                return new BookResult.Taken();
            }
            Appointment created = new Appointment(key, business, professional, service, interval, customer.pseudonym(),
                    Appointment.Status.CONFIRMED, true);
            tx.set(ref, document(created, key, phoneCipher == null ? null : phoneCipher.encrypt(customer.phone().phoneNumber()),
                    timestamp(clock.instant())));
            for (DocumentSnapshot day : daySnapshots) {
                List<Entry> entries = new ArrayList<>(entries(day));
                entries.add(new Entry(key, interval));
                tx.set(day.getReference(), dayDocument(day.getReference(), entries));
            }
            return new BookResult.Booked(created);
        });
    }

    @Override
    public RescheduleResult reschedule(String key, BusinessId business, String appointmentId, Interval interval,
            AgendaCustomer customer) {
        DocumentReference ref = appointmentRef(appointmentId);
        return transaction(tx -> {
            DocumentSnapshot doc = tx.get(ref).get();
            if (!doc.exists()) {
                return new RescheduleResult.NotFound();
            }
            Appointment current = appointment(doc);
            if (!owned(current, business, customer.pseudonym()) || !current.active()) {
                return new RescheduleResult.NotFound();
            }
            if (key.equals(doc.getString("actionKey")) && current.interval().equals(interval)) {
                return new RescheduleResult.Moved(current);
            }
            Set<DocumentReference> touched = new LinkedHashSet<>(dayRefs(business, current.professional(), current.interval()));
            List<DocumentReference> newDays = dayRefs(business, current.professional(), interval);
            touched.addAll(newDays);
            List<DocumentSnapshot> daySnapshots = tx.getAll(touched.toArray(DocumentReference[]::new)).get();
            List<DocumentSnapshot> target = daySnapshots.stream().filter(d -> newDays.contains(d.getReference())).toList();
            if (overlaps(target, interval, appointmentId)) {
                return new RescheduleResult.Taken();
            }
            Appointment moved = new Appointment(current.id(), business, current.professional(), current.service(), interval,
                    current.owner(), Appointment.Status.CONFIRMED, current.byAssistant());
            tx.set(ref, document(moved, key, doc.getString(PHONE), doc.getTimestamp(CREATED_AT)));
            for (DocumentSnapshot day : daySnapshots) {
                List<Entry> entries = new ArrayList<>(entries(day).stream().filter(e -> !e.id().equals(appointmentId)).toList());
                if (newDays.contains(day.getReference())) {
                    entries.add(new Entry(appointmentId, interval));
                }
                tx.set(day.getReference(), dayDocument(day.getReference(), entries));
            }
            return new RescheduleResult.Moved(moved);
        });
    }

    @Override
    public CancelResult cancel(String key, BusinessId business, String appointmentId, AgendaCustomer customer) {
        DocumentReference ref = appointmentRef(appointmentId);
        return transaction(tx -> {
            DocumentSnapshot doc = tx.get(ref).get();
            if (!doc.exists()) {
                return new CancelResult.NotFound();
            }
            Appointment current = appointment(doc);
            if (!owned(current, business, customer.pseudonym())) {
                return new CancelResult.NotFound();
            }
            if (!current.active()) {
                return new CancelResult.Cancelled(current);
            }
            List<DocumentSnapshot> daySnapshots = tx.getAll(
                    dayRefs(business, current.professional(), current.interval()).toArray(DocumentReference[]::new)).get();
            Appointment cancelled = new Appointment(current.id(), business, current.professional(), current.service(),
                    current.interval(), current.owner(), Appointment.Status.CANCELLED, current.byAssistant());
            tx.set(ref, document(cancelled, key, doc.getString(PHONE), doc.getTimestamp(CREATED_AT)));
            for (DocumentSnapshot day : daySnapshots) {
                tx.set(day.getReference(), dayDocument(day.getReference(),
                        entries(day).stream().filter(e -> !e.id().equals(appointmentId)).toList()));
            }
            return new CancelResult.Cancelled(cancelled);
        });
    }

    /**
     * Un solo campo en el filtro (start), que tiene índice solo: el estado y el teléfono se miran en código. Una cita
     * sin teléfono legible (de antes de guardarlo, o cifrada con otra clave) no sale.
     */
    @Override
    public List<AppointmentContact> startingBetween(Instant from, Instant to) {
        List<AppointmentContact> result = new ArrayList<>();
        for (DocumentSnapshot doc : await(firestore.collection(APPOINTMENTS)
                .whereGreaterThanOrEqualTo("start", timestamp(from))
                .whereLessThan("start", timestamp(to))
                .orderBy("start")
                .get()).getDocuments()) {
            Appointment a = appointment(doc);
            Timestamp createdAt = doc.getTimestamp(CREATED_AT);
            if (!a.active() || !a.byAssistant() || phoneCipher == null || createdAt == null) {
                continue;
            }
            phoneCipher.decrypt(doc.getString(PHONE))
                    .ifPresent(phone -> result.add(new AppointmentContact(a, new ContactId(phone), instant(createdAt))));
        }
        return result;
    }

    @Override
    public List<ListedAppointment> appointmentsOf(BusinessId business, Instant from, Instant to) {
        List<ListedAppointment> result = new ArrayList<>();
        for (DocumentSnapshot doc : await(firestore.collection(APPOINTMENTS)
                .whereEqualTo("business", business.value()).get()).getDocuments()) {
            Appointment a = appointment(doc);
            if (!a.active() || !a.byAssistant() || a.interval().start().isBefore(from) || !a.interval().start().isBefore(to)) {
                continue;
            }
            String hint = phoneCipher == null ? "" : phoneCipher.decrypt(doc.getString(PHONE))
                    .map(phone -> ExcludedContact.hintOf(new ContactId(phone))).orElse("");
            result.add(new ListedAppointment(a, hint));
        }
        result.sort(Comparator.comparing((ListedAppointment l) -> l.appointment().interval().start())
                .thenComparing(l -> l.appointment().id()));
        return result;
    }

    @Override
    public AgendaBlock block(String key, BusinessId business, String professional, Interval interval, AgendaBlock.Reason reason) {
        DocumentReference ref = firestore.collection(BLOCKS).document(key);
        List<DocumentReference> days = dayRefs(business, professional, interval);
        return transaction(tx -> {
            DocumentSnapshot existing = tx.get(ref).get();
            List<DocumentSnapshot> daySnapshots = tx.getAll(days.toArray(DocumentReference[]::new)).get();
            if (existing.exists()) {
                AgendaBlock block = block(existing);
                if (!block.business().equals(business)) {
                    throw new IllegalStateException("Clave de bloqueo repetida con otro negocio");
                }
                return block;
            }
            // En segundos, como se guarda: así la misma clave devuelve exactamente lo mismo al releerlo.
            AgendaBlock created = new AgendaBlock(key, business, professional, interval, reason,
                    clock.instant().truncatedTo(java.time.temporal.ChronoUnit.SECONDS));
            Map<String, Object> data = new HashMap<>();
            data.put("business", business.value());
            data.put("professional", professional);
            data.put("start", timestamp(interval.start()));
            data.put("end", timestamp(interval.end()));
            data.put("reason", reason.name());
            data.put("createdAt", timestamp(created.createdAt()));
            data.put("expireAt", timestamp(interval.end().plus(retention.of(business))));
            tx.set(ref, data);
            for (DocumentSnapshot day : daySnapshots) {
                List<Entry> entries = new ArrayList<>(entries(day));
                entries.add(new Entry(key, interval));
                tx.set(day.getReference(), dayDocument(day.getReference(), entries));
            }
            return created;
        });
    }

    @Override
    public boolean unblock(BusinessId business, String blockId) {
        DocumentReference ref = firestore.collection(BLOCKS).document(blockId);
        return transaction(tx -> {
            DocumentSnapshot doc = tx.get(ref).get();
            if (!doc.exists()) {
                return false;
            }
            AgendaBlock block = block(doc);
            if (!block.business().equals(business)) {
                return false;
            }
            List<DocumentReference> days = dayRefs(business, block.professional(), block.interval());
            List<DocumentSnapshot> daySnapshots = tx.getAll(days.toArray(DocumentReference[]::new)).get();
            for (DocumentSnapshot day : daySnapshots) {
                tx.set(day.getReference(), dayDocument(day.getReference(),
                        entries(day).stream().filter(e -> !e.id().equals(blockId)).toList()));
            }
            tx.delete(ref);
            return true;
        });
    }

    @Override
    public List<AgendaBlock> blocksOf(BusinessId business, Instant from, Instant to) {
        Interval span = new Interval(from, to);
        List<AgendaBlock> result = new ArrayList<>();
        for (DocumentSnapshot doc : await(firestore.collection(BLOCKS).whereEqualTo("business", business.value()).get())
                .getDocuments()) {
            AgendaBlock block = block(doc);
            if (block.interval().overlaps(span)) {
                result.add(block);
            }
        }
        result.sort(Comparator.comparing((AgendaBlock b) -> b.interval().start()).thenComparing(AgendaBlock::id));
        return result;
    }

    private static AgendaBlock block(DocumentSnapshot doc) {
        return new AgendaBlock(doc.getId(), new BusinessId(doc.getString("business")), doc.getString("professional"),
                new Interval(instant(doc.getTimestamp("start")), instant(doc.getTimestamp("end"))),
                AgendaBlock.Reason.valueOf(doc.getString("reason")), instant(doc.getTimestamp("createdAt")));
    }

    private static boolean owned(Appointment appointment, BusinessId business, ContactPseudonym owner) {
        return appointment.business().equals(business) && appointment.owner().equals(owner) && appointment.byAssistant();
    }

    private static boolean overlaps(List<DocumentSnapshot> days, Interval interval, String exclude) {
        for (DocumentSnapshot day : days) {
            for (Entry entry : entries(day)) {
                if (!entry.id().equals(exclude) && entry.interval().overlaps(interval)) {
                    return true;
                }
            }
        }
        return false;
    }

    private DocumentReference appointmentRef(String id) {
        return firestore.collection(APPOINTMENTS).document(id);
    }

    /** Los días UTC que toca el intervalo, en orden. */
    private List<DocumentReference> dayRefs(BusinessId business, String professional, Interval interval) {
        List<DocumentReference> refs = new ArrayList<>();
        LocalDate last = LocalDate.ofInstant(interval.end().minusNanos(1), ZoneOffset.UTC);
        for (LocalDate day = LocalDate.ofInstant(interval.start(), ZoneOffset.UTC); !day.isAfter(last); day = day.plusDays(1)) {
            refs.add(firestore.collection(DAYS).document(business.value() + "_" + professional + "_" + day));
        }
        return refs;
    }

    /** phone: el teléfono ya cifrado, o null; createdAt: cuándo se pidió, o null en una cita de antes de guardarlo. */
    private Map<String, Object> document(Appointment a, String actionKey, String phone, Timestamp createdAt) {
        Map<String, Object> data = new HashMap<>();
        if (phone != null) {
            data.put(PHONE, phone);
        }
        if (createdAt != null) {
            data.put(CREATED_AT, createdAt);
        }
        data.put("business", a.business().value());
        data.put("professional", a.professional());
        data.put("service", a.service());
        data.put("start", timestamp(a.interval().start()));
        data.put("end", timestamp(a.interval().end()));
        data.put("owner", a.owner().value());
        data.put("status", a.status().name());
        data.put("byAssistant", a.byAssistant());
        data.put("actionKey", actionKey);
        data.put("expireAt", timestamp(a.interval().end().plus(retention.of(a.business()))));
        return data;
    }

    private static Appointment appointment(DocumentSnapshot doc) {
        return new Appointment(doc.getId(), new BusinessId(doc.getString("business")), doc.getString("professional"),
                doc.getString("service"), new Interval(instant(doc.getTimestamp("start")), instant(doc.getTimestamp("end"))),
                new ContactPseudonym(doc.getString("owner")), Appointment.Status.valueOf(doc.getString("status")),
                Boolean.TRUE.equals(doc.getBoolean("byAssistant")));
    }

    /** El documento del día: su lista y la caducidad, la retención del negocio después de acabar ese día UTC. */
    private Map<String, Object> dayDocument(DocumentReference ref, List<Entry> entries) {
        String id = ref.getId();
        LocalDate day = LocalDate.parse(id.substring(id.lastIndexOf('_') + 1));
        BusinessId business = new BusinessId(id.substring(0, id.indexOf('_')));
        List<Map<String, Object>> list = entries.stream().map(e -> Map.<String, Object>of(
                "id", e.id(), "start", timestamp(e.interval().start()), "end", timestamp(e.interval().end()))).toList();
        return Map.of(LIST, list,
                "expireAt", timestamp(day.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC).plus(retention.of(business))));
    }

    @SuppressWarnings("unchecked")
    private static List<Entry> entries(DocumentSnapshot day) {
        Object raw = day.exists() ? day.get(LIST) : null;
        if (raw == null) {
            return List.of();
        }
        List<Entry> entries = new ArrayList<>();
        for (Map<String, Object> e : (List<Map<String, Object>>) raw) {
            entries.add(new Entry((String) e.get("id"),
                    new Interval(instant((Timestamp) e.get("start")), instant((Timestamp) e.get("end")))));
        }
        return entries;
    }

    private record Entry(String id, Interval interval) {
    }

    private <T> T transaction(Transaction.Function<T> body) {
        return await(firestore.runTransaction(body, TRANSACTION_OPTIONS));
    }

    private static <T> T await(com.google.api.core.ApiFuture<T> future) {
        try {
            return future.get();
        } catch (ExecutionException e) {
            throw new FirestoreAccessException("Error en la agenda de pruebas", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FirestoreAccessException("Interrumpido esperando a la agenda de pruebas", e);
        }
    }

    static Timestamp timestamp(Instant instant) {
        return Timestamp.ofTimeSecondsAndNanos(instant.getEpochSecond(), instant.getNano());
    }

    static Instant instant(Timestamp timestamp) {
        return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
    }
}
