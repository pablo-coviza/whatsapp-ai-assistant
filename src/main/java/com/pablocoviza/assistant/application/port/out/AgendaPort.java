package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.agenda.AgendaCustomer;
import com.pablocoviza.assistant.domain.agenda.Appointment;
import com.pablocoviza.assistant.domain.agenda.AppointmentContact;
import com.pablocoviza.assistant.domain.agenda.BusyInterval;
import com.pablocoviza.assistant.domain.agenda.Interval;
import com.pablocoviza.assistant.domain.model.BusinessId;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import com.pablocoviza.assistant.domain.agenda.AgendaBlock;
import com.pablocoviza.assistant.domain.agenda.ListedAppointment;

/**
 * La agenda del negocio (docs/agenda-citas.md, sección 5). Hoy, la agenda de pruebas en Firestore; mañana,
 * Booksy con acceso de socio, detrás de este mismo puerto. Las operaciones con efecto llevan una clave de
 * idempotencia: repetirlas con la misma clave no hace nada nuevo y devuelve lo mismo. Los casos de negocio
 * (hueco ocupado, cita que no es de ese cliente) van en el resultado; las excepciones son fallos técnicos.
 */
public interface AgendaPort {

    /** Lo ocupado de ese profesional que se solapa con span. */
    List<BusyInterval> busy(BusinessId business, String professional, Interval span);

    /** Citas confirmadas del cliente, creadas por el asistente, que empiezan después de from, por orden. */
    List<Appointment> upcoming(BusinessId business, AgendaCustomer customer, Instant from);

    /** La cita tal como está en la agenda, para la relectura. */
    Optional<Appointment> find(BusinessId business, String appointmentId);

    /** Reserva sin solapes. Con una clave ya usada, devuelve la cita que creó. */
    BookResult book(String key, BusinessId business, String professional, String service, Interval interval,
            AgendaCustomer customer);

    /**
     * Mueve una cita confirmada del cliente al hueco nuevo, que puede solaparse con la propia cita pero no con
     * otra. Una cita de otro cliente, cancelada o que no existe: NotFound.
     */
    RescheduleResult reschedule(String key, BusinessId business, String appointmentId, Interval interval,
            AgendaCustomer customer);

    /** Cancela una cita del cliente. Ya cancelada, devuelve Cancelled; de otro cliente o inexistente, NotFound. */
    CancelResult cancel(String key, BusinessId business, String appointmentId, AgendaCustomer customer);

    sealed interface BookResult {
        record Booked(Appointment appointment) implements BookResult {
        }

        record Taken() implements BookResult {
        }
    }

    sealed interface RescheduleResult {
        record Moved(Appointment appointment) implements RescheduleResult {
        }

        record Taken() implements RescheduleResult {
        }

        record NotFound() implements RescheduleResult {
        }
    }

    sealed interface CancelResult {
        record Cancelled(Appointment appointment) implements CancelResult {
        }

        record NotFound() implements CancelResult {
        }
    }

    /**
     * Las citas confirmadas del asistente, de todos los negocios, que empiezan en [from, to), con el teléfono del
     * cliente y cuándo se pidió cada una: lo que necesita el recordatorio (docs/recordatorios.md). Una cita de
     * antes de guardarse el teléfono no sale.
     */
    List<AppointmentContact> startingBetween(Instant from, Instant to);

    /**
     * Las citas confirmadas del asistente de ese negocio que empiezan en [from, to), por orden, con las tres últimas
     * cifras del cliente: lo que enseña el panel (docs/panel-negocio.md).
     */
    List<ListedAppointment> appointmentsOf(BusinessId business, Instant from, Instant to);

    /**
     * Cierra un tramo de un profesional (un hueco, un día, unas vacaciones): ocupa la agenda como una cita, en la misma
     * transacción que el día. Con una clave ya usada, devuelve el bloqueo que creó. No comprueba solapes: un cierre
     * puede caer sobre citas ya dadas, que siguen en la agenda para que el negocio las vea.
     */
    AgendaBlock block(String key, BusinessId business, String professional, Interval interval, AgendaBlock.Reason reason);

    /** Quita un bloqueo del negocio; false si no existe o es de otro. */
    boolean unblock(BusinessId business, String blockId);

    /** Los bloqueos del negocio que se solapan con [from, to), por orden de inicio. */
    List<AgendaBlock> blocksOf(BusinessId business, Instant from, Instant to);
}
