package com.pablocoviza.assistant.driven.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.AgendaPort;
import com.pablocoviza.assistant.application.port.out.AgendaPort.BookResult;
import com.pablocoviza.assistant.application.port.out.AgendaPort.CancelResult;
import com.pablocoviza.assistant.application.port.out.AgendaPort.RescheduleResult;
import com.pablocoviza.assistant.domain.agenda.AgendaCustomer;
import com.pablocoviza.assistant.domain.agenda.Appointment;
import com.pablocoviza.assistant.domain.agenda.BusyInterval;
import com.pablocoviza.assistant.domain.agenda.Interval;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import com.pablocoviza.assistant.domain.agenda.AppointmentContact;
import com.pablocoviza.assistant.domain.agenda.AgendaBlock;
import com.pablocoviza.assistant.domain.agenda.ListedAppointment;

/**
 * Lo que cualquier agenda tiene que cumplir detrás de AgendaPort (docs/agenda-citas.md, sección 5): la de
 * pruebas en memoria y en Firestore hoy, y la de Booksy cuando llegue.
 */
public abstract class AgendaPortContract {

    private static final Instant T = Instant.parse("2026-10-27T09:00:00Z");

    private final BusinessId business = new BusinessId("negocio-" + UUID.randomUUID().toString().substring(0, 8));
    private final AgendaCustomer lucia = customer("34600000001");
    private final AgendaCustomer otro = customer("34600000002");

    protected abstract AgendaPort agenda();

    @Test
    void reservaYReleeLaMismaCita() {
        AgendaPort agenda = agenda();
        Interval slot = slot(0, 30);

        BookResult result = agenda.book(key(), business, "p01", "s01", slot, lucia);

        assertThat(result).isInstanceOf(BookResult.Booked.class);
        Appointment booked = ((BookResult.Booked) result).appointment();
        assertThat(booked).isEqualTo(new Appointment(booked.id(), business, "p01", "s01", slot, lucia.pseudonym(),
                Appointment.Status.CONFIRMED, true));
        assertThat(agenda.find(business, booked.id())).contains(booked);
        assertThat(agenda.find(new BusinessId("otro-" + business.value()), booked.id())).isEmpty();
        assertThat(agenda.busy(business, "p01", slot(-60, 120))).containsExactly(new BusyInterval(booked.id(), slot));
        assertThat(agenda.upcoming(business, lucia, T.minusSeconds(1))).containsExactly(booked);
        assertThat(agenda.upcoming(business, otro, T.minusSeconds(1))).isEmpty();
        assertThat(agenda.upcoming(business, lucia, T)).as("solo las que empiezan después").isEmpty();
    }

    @Test
    void laMismaClaveDaLaMismaCita() {
        AgendaPort agenda = agenda();
        String key = key();

        BookResult first = agenda.book(key, business, "p01", "s01", slot(0, 30), lucia);
        BookResult second = agenda.book(key, business, "p01", "s01", slot(0, 30), lucia);

        assertThat(second).isEqualTo(first);
        assertThat(agenda.busy(business, "p01", slot(-60, 120))).hasSize(1);
    }

    @Test
    void noSolapaPeroSiDejaCitasSeguidas() {
        AgendaPort agenda = agenda();
        agenda.book(key(), business, "p01", "s01", slot(0, 30), lucia);

        assertThat(agenda.book(key(), business, "p01", "s01", slot(15, 30), otro)).isInstanceOf(BookResult.Taken.class);
        assertThat(agenda.book(key(), business, "p01", "s01", slot(-15, 30), otro)).isInstanceOf(BookResult.Taken.class);
        assertThat(agenda.book(key(), business, "p01", "s01", slot(30, 30), otro)).isInstanceOf(BookResult.Booked.class);
        assertThat(agenda.book(key(), business, "p01", "s01", slot(-30, 30), otro)).isInstanceOf(BookResult.Booked.class);
        assertThat(agenda.book(key(), business, "p02", "s01", slot(0, 30), otro)).as("otro profesional")
                .isInstanceOf(BookResult.Booked.class);
    }

    /** Diez reservas a la vez que se solapan: una sola, y ninguna excepción. */
    @Test
    void conReservasSimultaneasQueSeSolapanSoloQuedaUna() throws Exception {
        AgendaPort agenda = agenda();
        AtomicInteger next = new AtomicInteger();

        List<BookResult> results = UsageRepositoryContract.runConcurrently(10, () -> {
            int i = next.getAndIncrement();
            return agenda.book(key(), business, "p01", "s01", slot(i, 30), customer("3460000010" + i));
        });

        assertThat(results).filteredOn(BookResult.Booked.class::isInstance).hasSize(1);
        assertThat(results).filteredOn(BookResult.Taken.class::isInstance).hasSize(9);
        assertThat(agenda.busy(business, "p01", slot(-60, 240))).hasSize(1);
    }

    @Test
    void moverNoChocaConsigoMismaYLiberaElHuecoViejo() {
        AgendaPort agenda = agenda();
        String id = booked(agenda, slot(0, 30), lucia);
        String change = key();

        RescheduleResult moved = agenda.reschedule(change, business, id, slot(15, 30), lucia);

        assertThat(moved).isInstanceOf(RescheduleResult.Moved.class);
        assertThat(agenda.find(business, id)).get().extracting(Appointment::interval).isEqualTo(slot(15, 30));
        assertThat(agenda.busy(business, "p01", slot(-60, 240))).containsExactly(new BusyInterval(id, slot(15, 30)));
        assertThat(agenda.book(key(), business, "p01", "s01", slot(-15, 30), otro)).isInstanceOf(BookResult.Booked.class);
        assertThat(agenda.reschedule(change, business, id, slot(15, 30), lucia)).as("misma clave").isEqualTo(moved);
    }

    @Test
    void noMueveAUnHuecoOcupadoNiLaCitaDeOtro() {
        AgendaPort agenda = agenda();
        String mine = booked(agenda, slot(0, 30), lucia);
        booked(agenda, slot(60, 30), otro);

        assertThat(agenda.reschedule(key(), business, mine, slot(45, 30), lucia)).isInstanceOf(RescheduleResult.Taken.class);
        assertThat(agenda.reschedule(key(), business, mine, slot(120, 30), otro)).isInstanceOf(RescheduleResult.NotFound.class);
        assertThat(agenda.reschedule(key(), business, "no-existe", slot(120, 30), lucia))
                .isInstanceOf(RescheduleResult.NotFound.class);
        assertThat(agenda.find(business, mine)).get().extracting(Appointment::interval).isEqualTo(slot(0, 30));
    }

    @Test
    void cancelarSoloLaPropiaYLiberaElHueco() {
        AgendaPort agenda = agenda();
        String id = booked(agenda, slot(0, 30), lucia);

        assertThat(agenda.cancel(key(), business, id, otro)).isInstanceOf(CancelResult.NotFound.class);
        assertThat(agenda.cancel(key(), business, "no-existe", lucia)).isInstanceOf(CancelResult.NotFound.class);
        CancelResult cancelled = agenda.cancel(key(), business, id, lucia);

        assertThat(cancelled).isInstanceOf(CancelResult.Cancelled.class);
        assertThat(agenda.find(business, id)).get().extracting(Appointment::status).isEqualTo(Appointment.Status.CANCELLED);
        assertThat(agenda.busy(business, "p01", slot(-60, 120))).isEmpty();
        assertThat(agenda.upcoming(business, lucia, T.minusSeconds(1))).isEmpty();
        assertThat(agenda.cancel(key(), business, id, lucia)).as("cancelar dos veces").isInstanceOf(CancelResult.Cancelled.class);
        assertThat(agenda.reschedule(key(), business, id, slot(60, 30), lucia)).as("una cancelada no se mueve")
                .isInstanceOf(RescheduleResult.NotFound.class);
        assertThat(agenda.book(key(), business, "p01", "s01", slot(0, 30), otro)).isInstanceOf(BookResult.Booked.class);
    }

    /** Una cita que cruza la medianoche UTC choca con lo que haya a cada lado. */
    @Test
    void unaCitaQueCruzaLaMedianocheUtcOcupaLosDosDias() {
        AgendaPort agenda = agenda();
        Instant midnight = Instant.parse("2026-10-28T00:00:00Z");
        Interval crossing = new Interval(midnight.minusSeconds(1800), midnight.plusSeconds(1800));
        String id = booked(agenda, crossing, lucia);

        assertThat(agenda.book(key(), business, "p01", "s01", new Interval(midnight.plusSeconds(900), midnight.plusSeconds(2700)), otro))
                .isInstanceOf(BookResult.Taken.class);
        assertThat(agenda.busy(business, "p01", new Interval(midnight, midnight.plusSeconds(3600))))
                .containsExactly(new BusyInterval(id, crossing));
        assertThat(agenda.cancel(key(), business, id, lucia)).isInstanceOf(CancelResult.Cancelled.class);
        assertThat(agenda.busy(business, "p01", new Interval(midnight.minusSeconds(3600), midnight.plusSeconds(3600)))).isEmpty();
    }

    private String booked(AgendaPort agenda, Interval slot, AgendaCustomer customer) {
        return ((BookResult.Booked) agenda.book(key(), business, "p01", "s01", slot, customer)).appointment().id();
    }

    private static Interval slot(int minutesFromT, int minutes) {
        Instant start = T.plusSeconds(minutesFromT * 60L);
        return new Interval(start, start.plusSeconds(minutes * 60L));
    }

    /** Como las claves de propuesta: 22 caracteres base64url al azar. */
    private static String key() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 22);
    }

    private static AgendaCustomer customer(String phone) {
        String pseudonym = (UUID.nameUUIDFromBytes(phone.getBytes()).toString().replace("-", "") + "xxxxxxxx").substring(0, 22);
        return new AgendaCustomer(new ContactPseudonym(pseudonym), new ContactId(phone));
    }

    /** Lo que necesita el recordatorio: las confirmadas que empiezan en el tramo, con el teléfono y cuándo se pidieron. */
    @Test
    void startingBetweenDaLasConfirmadasConTelefonoYCuandoSePidieron() {
        AgendaPort agenda = agenda();
        Appointment booked = ((BookResult.Booked) agenda.book(key(), business, "p01", "s01", slot(0, 30), lucia)).appointment();
        Appointment later = ((BookResult.Booked) agenda.book(key(), business, "p01", "s01", slot(120, 30), otro)).appointment();
        Appointment cancelled = ((BookResult.Booked) agenda.book(key(), business, "p02", "s01", slot(60, 30), lucia)).appointment();
        agenda.cancel(key(), business, cancelled.id(), lucia);

        List<AppointmentContact> due = mine(agenda.startingBetween(T, T.plusSeconds(90 * 60)));

        assertThat(due).extracting(c -> c.appointment()).containsExactly(booked);
        assertThat(due.getFirst().phone()).isEqualTo(lucia.phone());
        assertThat(due.getFirst().createdAt()).isBetween(Instant.now().minusSeconds(60), Instant.now().plusSeconds(60));
        assertThat(mine(agenda.startingBetween(T, T.plusSeconds(180 * 60)))).extracting(c -> c.appointment())
                .containsExactly(booked, later);
        assertThat(mine(agenda.startingBetween(T.plusSeconds(1), T.plusSeconds(60)))).as("desde T incluido").isEmpty();
    }

    private List<AppointmentContact> mine(List<AppointmentContact> all) {
        return all.stream().filter(c -> c.appointment().business().equals(business)).toList();
    }

    /** Un bloqueo del panel ocupa la agenda como una cita: busy lo ve y no se reserva encima (docs/panel-negocio.md). */
    @Test
    void unBloqueoOcupaLaAgendaYNoSeReservaEncima() {
        AgendaPort agenda = agenda();
        String key = key();

        AgendaBlock block = agenda.block(key, business, "p01", slot(0, 60), AgendaBlock.Reason.HUECO);

        assertThat(block.id()).isEqualTo(key);
        assertThat(block.business()).isEqualTo(business);
        assertThat(block.professional()).isEqualTo("p01");
        assertThat(block.interval()).isEqualTo(slot(0, 60));
        assertThat(block.reason()).isEqualTo(AgendaBlock.Reason.HUECO);
        assertThat(agenda.block(key, business, "p01", slot(0, 60), AgendaBlock.Reason.HUECO)).as("misma clave").isEqualTo(block);
        assertThat(agenda.busy(business, "p01", slot(-60, 240))).containsExactly(new BusyInterval(key, slot(0, 60)));
        assertThat(agenda.busy(business, "p02", slot(-60, 240))).as("otro profesional").isEmpty();
        assertThat(agenda.book(key(), business, "p01", "s01", slot(30, 30), lucia)).isInstanceOf(BookResult.Taken.class);
        assertThat(agenda.book(key(), business, "p01", "s01", slot(60, 30), lucia)).isInstanceOf(BookResult.Booked.class);
        assertThat(agenda.blocksOf(business, T.minusSeconds(3600), T.plusSeconds(3600 * 4))).containsExactly(block);
        assertThat(agenda.blocksOf(business, T.plusSeconds(3600), T.plusSeconds(3600 * 4))).as("[from, to) por solape").isEmpty();
        assertThat(agenda.blocksOf(new BusinessId("otro-" + business.value()), T.minusSeconds(3600), T.plusSeconds(3600 * 4))).isEmpty();
    }

    @Test
    void quitarElBloqueoLiberaElHuecoYSoloLoQuitaSuNegocio() {
        AgendaPort agenda = agenda();
        AgendaBlock block = agenda.block(key(), business, "p01", slot(0, 60), AgendaBlock.Reason.CIERRE);
        String booked = booked(agenda, slot(120, 30), lucia);

        assertThat(agenda.unblock(new BusinessId("otro-" + business.value()), block.id())).isFalse();
        assertThat(agenda.unblock(business, booked)).as("una cita no es un bloqueo").isFalse();
        assertThat(agenda.unblock(business, block.id())).isTrue();
        assertThat(agenda.unblock(business, block.id())).as("ya quitado").isFalse();

        assertThat(agenda.busy(business, "p01", slot(-60, 100))).isEmpty();
        assertThat(agenda.blocksOf(business, T.minusSeconds(3600), T.plusSeconds(3600 * 4))).isEmpty();
        assertThat(agenda.book(key(), business, "p01", "s01", slot(0, 30), lucia)).isInstanceOf(BookResult.Booked.class);
        assertThat(agenda.find(business, booked)).as("la cita sigue").isPresent();
    }

    /** Una mover tampoco cae sobre un bloqueo, y un cierre puede caer sobre citas ya dadas, que siguen. */
    @Test
    void unCierreCaeSobreCitasDadasYNadaSeMueveEncimaDeEl() {
        AgendaPort agenda = agenda();
        String id = booked(agenda, slot(0, 30), lucia);

        AgendaBlock block = agenda.block(key(), business, "p01", slot(-30, 120), AgendaBlock.Reason.VACACIONES);

        assertThat(agenda.find(business, id)).get().extracting(Appointment::status).isEqualTo(Appointment.Status.CONFIRMED);
        assertThat(agenda.busy(business, "p01", slot(-60, 240)))
                .containsExactlyInAnyOrder(new BusyInterval(id, slot(0, 30)), new BusyInterval(block.id(), slot(-30, 120)));
        assertThat(agenda.reschedule(key(), business, id, slot(60, 30), lucia)).isInstanceOf(RescheduleResult.Taken.class);
        assertThat(agenda.reschedule(key(), business, id, slot(120, 30), lucia)).isInstanceOf(RescheduleResult.Moved.class);
    }

    /** Lo que enseña el panel: las citas del negocio del tramo, por orden, con las tres últimas cifras del cliente. */
    @Test
    void appointmentsOfDaLasDelNegocioConLasCifrasDelCliente() {
        AgendaPort agenda = agenda();
        Appointment later = ((BookResult.Booked) agenda.book(key(), business, "p02", "s02", slot(120, 30), otro)).appointment();
        Appointment first = ((BookResult.Booked) agenda.book(key(), business, "p01", "s01", slot(0, 30), lucia)).appointment();
        String cancelled = booked(agenda, slot(60, 30), lucia);
        agenda.cancel(key(), business, cancelled, lucia);
        agenda.block(key(), business, "p01", slot(30, 30), AgendaBlock.Reason.HUECO);

        List<ListedAppointment> listed = agenda.appointmentsOf(business, T, T.plusSeconds(180 * 60));

        assertThat(listed).extracting(ListedAppointment::appointment).containsExactly(first, later);
        assertThat(listed).extracting(ListedAppointment::hint).containsExactly("001", "002");
        assertThat(agenda.appointmentsOf(business, T.plusSeconds(1), T.plusSeconds(60))).as("desde from incluido").isEmpty();
        assertThat(agenda.appointmentsOf(new BusinessId("otro-" + business.value()), T, T.plusSeconds(180 * 60))).isEmpty();
    }
}
