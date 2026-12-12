package com.pablocoviza.assistant.driven.memory;

import com.pablocoviza.assistant.application.port.out.AgendaPort;
import com.pablocoviza.assistant.domain.agenda.AgendaCustomer;
import com.pablocoviza.assistant.domain.agenda.Appointment;
import com.pablocoviza.assistant.domain.agenda.AppointmentContact;
import com.pablocoviza.assistant.domain.agenda.BusyInterval;
import com.pablocoviza.assistant.domain.agenda.Interval;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactId;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import com.pablocoviza.assistant.domain.agenda.AgendaBlock;
import com.pablocoviza.assistant.domain.agenda.ListedAppointment;
import com.pablocoviza.assistant.domain.model.ExcludedContact;
import java.util.ArrayList;

/**
 * Agenda de pruebas en memoria, para desarrollo y tests: una sola instancia. Cumple el mismo contrato que la
 * de Firestore (AgendaPortContract); los métodos sincronizados hacen de transacción.
 */
public class InMemoryAgenda implements AgendaPort {

    private final Map<String, Stored> byId = new HashMap<>();
    private final Map<String, AgendaBlock> blocks = new HashMap<>();
    private final Clock clock;

    /** Lo guardado de cada cita: también el teléfono y cuándo se pidió, como la agenda de Firestore. */
    private record Stored(Appointment appointment, String lastKey, ContactId phone, Instant createdAt) {

        Stored with(Appointment appointment, String key) {
            return new Stored(appointment, key, phone, createdAt);
        }
    }

    public InMemoryAgenda() {
        this(Clock.systemUTC());
    }

    /** clock: para apuntar cuándo se pide cada cita. */
    public InMemoryAgenda(Clock clock) {
        this.clock = clock;
    }

    @Override
    public synchronized List<BusyInterval> busy(BusinessId business, String professional, Interval span) {
        List<BusyInterval> busy = new ArrayList<>(byId.values().stream()
                .map(Stored::appointment)
                .filter(a -> a.active() && a.business().equals(business) && a.professional().equals(professional)
                        && a.interval().overlaps(span))
                .map(a -> new BusyInterval(a.id(), a.interval()))
                .toList());
        blocks.values().stream()
                .filter(b -> b.business().equals(business) && b.professional().equals(professional) && b.interval().overlaps(span))
                .forEach(b -> busy.add(new BusyInterval(b.id(), b.interval())));
        return List.copyOf(busy);
    }

    @Override
    public synchronized List<Appointment> upcoming(BusinessId business, AgendaCustomer customer, Instant from) {
        return byId.values().stream()
                .map(Stored::appointment)
                .filter(a -> a.active() && a.byAssistant() && a.business().equals(business)
                        && a.owner().equals(customer.pseudonym()) && a.interval().start().isAfter(from))
                .sorted(Comparator.comparing((Appointment a) -> a.interval().start()))
                .toList();
    }

    @Override
    public synchronized Optional<Appointment> find(BusinessId business, String appointmentId) {
        return Optional.ofNullable(byId.get(appointmentId)).map(Stored::appointment)
                .filter(a -> a.business().equals(business));
    }

    @Override
    public synchronized BookResult book(String key, BusinessId business, String professional, String service,
            Interval interval, AgendaCustomer customer) {
        Stored existing = byId.get(key);
        if (existing != null) {
            Appointment a = existing.appointment();
            if (!a.business().equals(business) || !a.owner().equals(customer.pseudonym())) {
                throw new IllegalStateException("Clave de reserva repetida con otro negocio o cliente");
            }
            return new BookResult.Booked(a);
        }
        if (overlaps(business, professional, interval, null)) {
            return new BookResult.Taken();
        }
        Appointment created = new Appointment(key, business, professional, service, interval, customer.pseudonym(),
                Appointment.Status.CONFIRMED, true);
        byId.put(key, new Stored(created, key, customer.phone(), clock.instant()));
        return new BookResult.Booked(created);
    }

    @Override
    public synchronized RescheduleResult reschedule(String key, BusinessId business, String appointmentId,
            Interval interval, AgendaCustomer customer) {
        Stored stored = byId.get(appointmentId);
        if (!owned(stored, business, customer) || !stored.appointment().active()) {
            return new RescheduleResult.NotFound();
        }
        Appointment current = stored.appointment();
        if (key.equals(stored.lastKey()) && current.interval().equals(interval)) {
            return new RescheduleResult.Moved(current);
        }
        if (overlaps(business, current.professional(), interval, appointmentId)) {
            return new RescheduleResult.Taken();
        }
        Appointment moved = new Appointment(current.id(), business, current.professional(), current.service(), interval,
                current.owner(), Appointment.Status.CONFIRMED, current.byAssistant());
        byId.put(appointmentId, stored.with(moved, key));
        return new RescheduleResult.Moved(moved);
    }

    @Override
    public synchronized CancelResult cancel(String key, BusinessId business, String appointmentId, AgendaCustomer customer) {
        Stored stored = byId.get(appointmentId);
        if (!owned(stored, business, customer)) {
            return new CancelResult.NotFound();
        }
        Appointment current = stored.appointment();
        if (!current.active()) {
            return new CancelResult.Cancelled(current);
        }
        Appointment cancelled = new Appointment(current.id(), business, current.professional(), current.service(),
                current.interval(), current.owner(), Appointment.Status.CANCELLED, current.byAssistant());
        byId.put(appointmentId, stored.with(cancelled, key));
        return new CancelResult.Cancelled(cancelled);
    }

    @Override
    public synchronized List<AppointmentContact> startingBetween(Instant from, Instant to) {
        return byId.values().stream()
                .filter(s -> s.appointment().active() && s.appointment().byAssistant()
                        && !s.appointment().interval().start().isBefore(from) && s.appointment().interval().start().isBefore(to))
                .sorted(Comparator.comparing((Stored s) -> s.appointment().interval().start()))
                .map(s -> new AppointmentContact(s.appointment(), s.phone(), s.createdAt()))
                .toList();
    }

    private static boolean owned(Stored stored, BusinessId business, AgendaCustomer customer) {
        return stored != null && stored.appointment().business().equals(business)
                && stored.appointment().owner().equals(customer.pseudonym()) && stored.appointment().byAssistant();
    }

    @Override
    public synchronized List<ListedAppointment> appointmentsOf(BusinessId business, Instant from, Instant to) {
        return byId.values().stream()
                .filter(s -> s.appointment().active() && s.appointment().byAssistant() && s.appointment().business().equals(business)
                        && !s.appointment().interval().start().isBefore(from) && s.appointment().interval().start().isBefore(to))
                .sorted(Comparator.comparing((Stored s) -> s.appointment().interval().start()))
                .map(s -> new ListedAppointment(s.appointment(), ExcludedContact.hintOf(s.phone())))
                .toList();
    }

    @Override
    public synchronized AgendaBlock block(String key, BusinessId business, String professional, Interval interval,
            AgendaBlock.Reason reason) {
        AgendaBlock existing = blocks.get(key);
        if (existing != null) {
            if (!existing.business().equals(business)) {
                throw new IllegalStateException("Clave de bloqueo repetida con otro negocio");
            }
            return existing;
        }
        AgendaBlock created = new AgendaBlock(key, business, professional, interval, reason, clock.instant());
        blocks.put(key, created);
        return created;
    }

    @Override
    public synchronized boolean unblock(BusinessId business, String blockId) {
        AgendaBlock block = blocks.get(blockId);
        if (block == null || !block.business().equals(business)) {
            return false;
        }
        blocks.remove(blockId);
        return true;
    }

    @Override
    public synchronized List<AgendaBlock> blocksOf(BusinessId business, Instant from, Instant to) {
        return blocks.values().stream()
                .filter(b -> b.business().equals(business) && b.interval().overlaps(new Interval(from, to)))
                .sorted(Comparator.comparing((AgendaBlock b) -> b.interval().start()).thenComparing(AgendaBlock::id))
                .toList();
    }

    private boolean overlaps(BusinessId business, String professional, Interval interval, String exclude) {
        boolean appointment = byId.values().stream()
                .map(Stored::appointment)
                .anyMatch(a -> a.active() && !a.id().equals(exclude) && a.business().equals(business)
                        && a.professional().equals(professional) && a.interval().overlaps(interval));
        return appointment || blocks.values().stream()
                .anyMatch(b -> b.business().equals(business) && b.professional().equals(professional) && b.interval().overlaps(interval));
    }
}
