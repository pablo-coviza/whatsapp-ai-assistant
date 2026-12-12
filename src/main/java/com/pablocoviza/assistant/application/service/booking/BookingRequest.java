package com.pablocoviza.assistant.application.service.booking;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Objects;

/**
 * Lo que pide el cliente en su frase, entendido por el código (docs/agenda-citas.md, 13). Cualquier parte
 * puede faltar. service: el id del servicio, o null si no lo nombra o nombra dos (serviceAmbiguous).
 * professional: el id de quien pide que le atienda («con Marc»), o null.
 */
record BookingRequest(Intent intent, String service, boolean serviceAmbiguous, When when, String professional) {

    static final BookingRequest NONE = new BookingRequest(Intent.NONE, null, false, When.ANY, null);

    BookingRequest {
        Objects.requireNonNull(intent, "intent");
        Objects.requireNonNull(when, "when");
    }

    enum Intent {
        /** Pedir cita. */
        BOOK,
        /** Cambiar una suya. */
        CHANGE,
        /** Cancelar una suya. */
        CANCEL,
        /** Ver las suyas («mis citas», «¿a qué hora era mi cita?»). */
        MANAGE,
        /** Un «sí» suelto. */
        YES,
        /** «BAJA»: no quiere recordatorios. */
        OPT_OUT,
        NONE
    }

    /** Si dice algo más que «quiero cita»: un servicio (aunque sea ambiguo), cuándo o con quién. */
    boolean specific() {
        return service != null || serviceAmbiguous || !when.isEmpty() || professional != null;
    }

    /** Franja del día. MORNING: empieza antes de las 14:00; AFTERNOON: desde las 14:00; LATE: lo último del día. */
    enum DayPart {
        MORNING("manana"), AFTERNOON("tarde"), LATE("ultima");

        private final String wire;

        DayPart(String wire) {
            this.wire = wire;
        }

        String wire() {
            return wire;
        }

        static DayPart fromWire(String wire) {
            for (DayPart part : values()) {
                if (part.wire.equals(wire)) {
                    return part;
                }
            }
            throw new IllegalArgumentException("Franja desconocida");
        }
    }

    /** Cómo va la hora: «a las 5» (AT), «a partir de las 5» (FROM), «antes de las 5» (UNTIL). */
    enum TimeMode {
        AT("a"), FROM("d"), UNTIL("h");

        private final String wire;

        TimeMode(String wire) {
            this.wire = wire;
        }

        String wire() {
            return wire;
        }

        static TimeMode fromWire(String wire) {
            for (TimeMode mode : values()) {
                if (mode.wire.equals(wire)) {
                    return mode;
                }
            }
            throw new IllegalArgumentException("Modo de hora desconocido");
        }
    }

    /** Cuándo: día, franja y hora, en hora local del negocio. time y mode van juntos o faltan los dos. */
    record When(LocalDate date, DayPart part, LocalTime time, TimeMode mode) {

        static final When ANY = new When(null, null, null, null);

        When {
            if ((time == null) != (mode == null)) {
                throw new IllegalArgumentException("La hora y su modo van juntos");
            }
        }

        boolean isEmpty() {
            return date == null && part == null && time == null;
        }
    }
}
