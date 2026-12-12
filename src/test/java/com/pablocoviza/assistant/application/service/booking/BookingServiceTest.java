package com.pablocoviza.assistant.application.service.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.application.port.out.AgendaPort;
import com.pablocoviza.assistant.application.service.booking.BookingService.Reply;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Booking;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.BookingAction;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.BookingEntry;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.BookingStep;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.BookingUnderstood;
import com.pablocoviza.assistant.domain.agenda.AgendaCustomer;
import com.pablocoviza.assistant.domain.agenda.AgendaSettings;
import com.pablocoviza.assistant.domain.agenda.Appointment;
import com.pablocoviza.assistant.domain.agenda.AppointmentContact;
import com.pablocoviza.assistant.domain.agenda.BusyInterval;
import com.pablocoviza.assistant.domain.agenda.Interval;
import com.pablocoviza.assistant.domain.agenda.Proposal;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.BusinessNotice;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.IncomingMessage.Choice;
import com.pablocoviza.assistant.domain.model.OutgoingMessage;
import com.pablocoviza.assistant.domain.model.OutgoingMessage.Buttons;
import com.pablocoviza.assistant.domain.model.OutgoingMessage.ListMenu;
import com.pablocoviza.assistant.domain.model.OutgoingMessage.Text;
import com.pablocoviza.assistant.driven.memory.InMemoryAgenda;
import com.pablocoviza.assistant.driven.memory.InMemoryConsentRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryProposalRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryUsageRepository;
import com.pablocoviza.assistant.support.AgendaFixtures;
import com.pablocoviza.assistant.support.FakeTelemetry;
import com.pablocoviza.assistant.support.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.math.BigDecimal;
import com.pablocoviza.assistant.domain.agenda.BookableService;
import org.junit.jupiter.api.Test;
import com.pablocoviza.assistant.domain.agenda.ReminderSettings;
import com.pablocoviza.assistant.domain.model.ReminderConsent;

/**
 * La cita de punta a punta con la agenda y las propuestas en memoria y un reloj fijo: lunes 26/10/2026 a
 * las 9:00 de Madrid. Los mismos casos contra el emulador de Firestore están en BookingFirestoreTest.
 */
class BookingServiceTest {

    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    private static final LocalDate TUESDAY = LocalDate.of(2026, 10, 27);
    private static final AgendaCustomer LUCIA = customer("34600000001", "Q2f9xT_k3LmZ0aB7c-RwYe");
    private static final AgendaCustomer PEDRO = customer("34600000002", "Zz9xT_k3LmZ0aB7c-RwYe0");

    private final MutableClock clock = new MutableClock(Instant.parse("2026-10-26T08:00:00Z"), MADRID);
    private final FakeTelemetry telemetry = new FakeTelemetry();
    private final List<BusinessNotice> notices = new ArrayList<>();
    /** Las consultas pendientes del panel, para la cita sin comprobar. */
    private final com.pablocoviza.assistant.driven.memory.InMemoryPendingQuestionRepository questions =
            new com.pablocoviza.assistant.driven.memory.InMemoryPendingQuestionRepository();
    private AgendaPort agenda = new InMemoryAgenda();
    private final InMemoryProposalRepository proposals = new InMemoryProposalRepository();
    private final InMemoryUsageRepository usage = new InMemoryUsageRepository();
    private final InMemoryConsentRepository consents = new InMemoryConsentRepository();
    private Business business = AgendaFixtures.business(AgendaFixtures.barberiaCentro());
    private int refs;

    @Test
    void reservaDePuntaAPuntaConElResumenYLaRelectura() {
        Buttons suggestion = buttons(text(LUCIA, "Hola, ¿tenéis hueco el martes para cortarme el pelo?"));
        assertThat(suggestion.body()).isEqualTo("Corte caballero, martes 27 de octubre. Elige la hora:");
        assertThat(suggestion.buttons()).extracting(OutgoingMessage.Button::title).containsExactly("10:00", "10:15", "Otras horas");

        ListMenu hours = list(tap(LUCIA, suggestion.buttons().getLast().id()));
        assertThat(hours.body()).isEqualTo("Corte caballero, martes 27 de octubre. Elige la hora:");
        assertThat(hours.rows().getFirst().title()).isEqualTo("10:00");
        assertThat(hours.rows().getFirst().description()).isEqualTo("Hasta las 10:30");
        assertThat(hours.rows().getLast().title()).isEqualTo("Más horas");

        Buttons summary = buttons(tap(LUCIA, row(hours, "10:30")));
        assertThat(summary.body()).isEqualTo("""
                Corte caballero (30 min, 15 €)
                Martes 27 de octubre, a las 10:30
                Barbería Centro, Calle Inventada, 1, 46000 Valencia

                ¿Te la reservo?""");
        assertThat(summary.buttons()).extracting(OutgoingMessage.Button::title).containsExactly("Reservar", "Otra hora", "No, gracias");
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).as("sin pulsar, nada").isEmpty();

        Text done = text(tap(LUCIA, summary.buttons().getFirst().id()));

        assertThat(done.body()).isEqualTo("""
                ¡Listo! Te esperamos:

                Corte caballero (15 €)
                Martes 27 de octubre, a las 10:30
                Calle Inventada, 1, 46000 Valencia

                Si te surge algo, escríbeme por ejemplo «cámbiala al martes a las 6» o «cancélala».""");
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).singleElement()
                .satisfies(a -> {
                    assertThat(a.interval()).isEqualTo(new Interval(at(TUESDAY, 10, 30), at(TUESDAY, 11, 0)));
                    assertThat(a.service()).isEqualTo("s01");
                    assertThat(a.owner()).isEqualTo(LUCIA.pseudonym());
                });
        assertThat(telemetry.of(Booking.class)).extracting(Booking::step).containsExactly(BookingStep.SUGERENCIA,
                BookingStep.HORAS, BookingStep.PROPUESTA, BookingStep.HECHA);
        assertThat(telemetry.of(Booking.class).getFirst().understood()).isEqualTo(new BookingUnderstood(true, true, false));
        Booking last = telemetry.of(Booking.class).getLast();
        assertThat(last.understood()).as("una pulsación no es un texto").isNull();
        assertThat(last.action()).isEqualTo(BookingAction.RESERVAR);
        assertThat(last.entry()).isEqualTo(BookingEntry.BOTON);
        assertThat(last.leadMinutes()).isEqualTo(25 * 60 + 30);
    }

    /** «Quiero cita» sin más: los servicios, y al elegir uno, lo primero libre y el resto de días. */
    @Test
    void sinDecirNadaLosServiciosLlevanAloPrimeroLibre() {
        ListMenu services = list(text(LUCIA, "Quiero cita"));
        assertThat(services.body()).isEqualTo("Elige el servicio y te enseño los huecos libres.");
        assertThat(services.rows()).extracting(OutgoingMessage.Row::title)
                .containsExactly("Corte caballero", "Corte y barba", "Corte de niño", "Barba", "Mechas", "Color");
        assertThat(services.rows().getFirst().description()).isEqualTo("30 min · 15 €");
        assertThat(services.rows().getFirst().id()).isEqualTo("v1|pide|s01|-|-|-|-");

        Buttons suggestion = buttons(tap(LUCIA, services.rows().getFirst().id()));
        assertThat(suggestion.body()).isEqualTo("Corte caballero (30 min, 15 €). Lo primero que tengo:");
        assertThat(suggestion.buttons()).extracting(OutgoingMessage.Button::title)
                .containsExactly("Lun 26, 10:00", "Lun 26, 10:15", "Otro día");

        ListMenu days = list(tap(LUCIA, suggestion.buttons().getLast().id()));
        assertThat(days.body()).isEqualTo("Corte caballero (30 min, 15 €). ¿Qué día te viene bien?");
        assertThat(days.rows().getFirst().title()).isEqualTo("Lunes 26 de octubre");
        assertThat(days.rows().getFirst().description()).isEqualTo("Desde las 10:00");
        assertThat(list(tap(LUCIA, row(days, "Martes 27 de octubre"))).body())
                .isEqualTo("Corte caballero, martes 27 de octubre. Elige la hora:");
    }

    /** La frase entera con la hora libre: el resumen directo, y la cita con un solo toque (docs/agenda-citas.md, 13). */
    @Test
    void unaFraseConLaHoraLibreVaDirectaAlResumen() {
        Buttons summary = buttons(text(LUCIA, "¿Tienes hueco mañana a las 5 para un corte?"));

        assertThat(summary.body()).contains("Martes 27 de octubre, a las 17:00");
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).as("sin pulsar, nada").isEmpty();
        tap(LUCIA, summary.buttons().getFirst().id());
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).singleElement()
                .extracting(Appointment::interval).isEqualTo(new Interval(at(TUESDAY, 17, 0), at(TUESDAY, 17, 30)));
        assertThat(telemetry.of(Booking.class)).extracting(Booking::step).containsExactly(BookingStep.PROPUESTA, BookingStep.HECHA);
        assertThat(telemetry.of(Booking.class).getFirst()).satisfies(e -> {
            assertThat(e.entry()).isEqualTo(BookingEntry.TEXTO);
            assertThat(e.understood()).isEqualTo(new BookingUnderstood(true, true, true));
        });
    }

    @Test
    void conLaHoraOcupadaOfreceLasDosMasCercanas() {
        book(PEDRO, "s01", 17, 0);

        Buttons suggestion = buttons(text(LUCIA, "¿Tienes hueco mañana a las 5 para un corte?"));

        assertThat(suggestion.body()).isEqualTo("Corte caballero, martes 27 de octubre. A las 17:00 no tengo hueco; lo más cerca:");
        assertThat(suggestion.buttons()).extracting(OutgoingMessage.Button::title).containsExactly("16:30", "17:30", "Otras horas");
        assertThat(suggestion.buttons().getLast().id()).isEqualTo("v1|dia|s01|2026-10-27");
        Buttons summary = buttons(tap(LUCIA, suggestion.buttons().get(1).id()));
        assertThat(summary.body()).contains("Martes 27 de octubre, a las 17:30");
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).isEmpty();
        assertThat(telemetry.of(Booking.class).stream().filter(e -> e.entry() == BookingEntry.TEXTO))
                .extracting(Booking::step).containsExactly(BookingStep.SUGERENCIA);
    }

    @Test
    void conFranjaHoraDesdeOHastaSeQuedaDentro() {
        assertThat(buttons(text(LUCIA, "Barba el miércoles por la tarde")).buttons())
                .extracting(OutgoingMessage.Button::title).containsExactly("15:30", "15:45", "Otras horas");
        assertThat(buttons(text(LUCIA, "Barba el miércoles por la mañana")).buttons())
                .extracting(OutgoingMessage.Button::title).containsExactly("10:00", "10:15", "Otras horas");
        assertThat(buttons(text(LUCIA, "Barba el miércoles a última hora")).buttons())
                .extracting(OutgoingMessage.Button::title).containsExactly("19:30", "19:45", "Otras horas");
        assertThat(buttons(text(LUCIA, "Barba el miércoles a partir de las 6 y cuarto")).buttons())
                .extracting(OutgoingMessage.Button::title).containsExactly("18:15", "18:30", "Otras horas");
        assertThat(buttons(text(LUCIA, "Barba el miércoles antes de las 12")).buttons())
                .extracting(OutgoingMessage.Button::title).containsExactly("11:30", "11:45", "Otras horas");
        // A las 14:00 cierra a mediodía: lo más cerca son las dos de antes (las 15:30 quedan a hora y media).
        assertThat(buttons(text(LUCIA, "Barba el miércoles a las 2")).buttons())
                .extracting(OutgoingMessage.Button::title).containsExactly("13:30", "13:45", "Otras horas");
    }

    @Test
    void siEseDiaNoQuedaNadaOfreceLosSiguientes() {
        Buttons closed = buttons(text(LUCIA, "Quiero un corte el domingo"));
        assertThat(closed.body()).isEqualTo("El domingo 1 de noviembre no abrimos.\n\nCorte caballero (30 min, 15 €). Lo siguiente que tengo:");
        assertThat(closed.buttons()).extracting(OutgoingMessage.Button::title)
                .containsExactly("Lun 2, 10:00", "Lun 2, 10:15", "Otro día");
        assertThat(closed.buttons().getLast().id()).isEqualTo("v1|dias|s01|2026-10-26");

        // Hoy por la tarde ya ha pasado a las 21:00: con hora, el hueco más cerca de cada uno de los días siguientes.
        clock.advance(Duration.ofHours(12));
        Buttons late = buttons(text(LUCIA, "¿Me cortas esta tarde a las 6?"));
        assertThat(late.body()).isEqualTo("El lunes 26 de octubre no me queda hueco.\n\n"
                + "Corte caballero (30 min, 15 €). Lo siguiente que tengo cerca de las 18:00:");
        assertThat(late.buttons()).extracting(OutgoingMessage.Button::title)
                .containsExactly("Mar 27, 18:00", "Mié 28, 18:00", "Otro día");
    }

    @Test
    void sinDiaLoPrimeroQueCuadra() {
        assertThat(buttons(text(LUCIA, "Quiero un corte a las 6")).body())
                .isEqualTo("Corte caballero (30 min, 15 €). Lo primero que tengo cerca de las 18:00:");
        assertThat(buttons(text(LUCIA, "Quiero un corte a las 6")).buttons()).extracting(OutgoingMessage.Button::title)
                .containsExactly("Lun 26, 18:00", "Mar 27, 18:00", "Otro día");
        assertThat(buttons(text(LUCIA, "mechas por la tarde")).buttons()).extracting(OutgoingMessage.Button::title)
                .containsExactly("Lun 26, 15:30", "Lun 26, 15:45", "Otro día");
    }

    @Test
    void fueraDelHorizonteLoDiceYEnsenaLosDias() {
        ListMenu beyond = list(text(LUCIA, "Quiero un corte el 20 de noviembre a las 5"));

        assertThat(beyond.body()).startsWith("Por WhatsApp solo puedo darte cita hasta el domingo 8 de noviembre.\n\n"
                + "Corte caballero (30 min, 15 €).");
    }

    /** Sin servicio, la lista; la fila lleva lo que pidió y al pulsarla salen esos huecos. */
    @Test
    void sinServicioLaListaLlevaLoPedido() {
        ListMenu services = list(text(LUCIA, "¿Tenéis hueco mañana por la tarde?"));
        assertThat(services.body()).isEqualTo("Elige el servicio y te busco hueco el martes 27 de octubre por la tarde.");
        assertThat(row(services, "Barba")).isEqualTo("v1|pide|s04|2026-10-27|tarde|-|-");

        Buttons suggestion = buttons(tap(LUCIA, row(services, "Barba")));

        assertThat(suggestion.body()).isEqualTo("Barba, martes 27 de octubre por la tarde. Elige la hora:");
        assertThat(suggestion.buttons()).extracting(OutgoingMessage.Button::title).containsExactly("15:30", "15:45", "Otras horas");
        // Dos servicios en la frase: se pregunta cuál, con el resto de lo pedido.
        assertThat(list(text(LUCIA, "Corte y mechas el viernes a las 6")).rows().getFirst().id())
                .isEqualTo("v1|pide|s01|2026-10-30|-|1800|a");
        // Pulsada días después, la fila de un día pasado no ofrece ese día.
        clock.advance(Duration.ofDays(3));
        assertThat(list(tap(LUCIA, row(services, "Barba"))).body()).startsWith("Ese día ya ha pasado.");
    }

    /** «Mañana» es el día siguiente al del mensaje, aunque se procese pasada la medianoche. */
    @Test
    void mananaCuentaDesdeElMensajeNoDesdeQueSeProcesa() {
        clock.advance(Duration.ofHours(15).plusMinutes(5));
        Instant sentAt = clock.instant().minus(Duration.ofMinutes(20));

        Buttons summary = buttons(service().onText(business, LUCIA, "Corte mañana a las 5", sentAt, ref())
                .map(Reply::message));

        assertThat(summary.body()).contains("Martes 27 de octubre, a las 17:00");
    }

    @Test
    void cancelaYCambiaConUnaFrase() {
        String first = book(LUCIA, "s01", 10, 30);

        Buttons cancel = buttons(text(LUCIA, "Cancélala"));
        assertLastStep(BookingStep.PROPUESTA, BookingAction.CANCELAR);
        Buttons change = buttons(text(LUCIA, "Mejor cámbiala al miércoles a las 6"));
        assertLastStep(BookingStep.PROPUESTA, BookingAction.CAMBIAR);
        assertThat(change.body()).contains("Ahora: miércoles 28 de octubre, a las 18:00");
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).as("sin pulsar, nada").singleElement()
                .extracting(Appointment::interval).isEqualTo(new Interval(at(TUESDAY, 10, 30), at(TUESDAY, 11, 0)));

        tap(LUCIA, change.buttons().getFirst().id());
        assertLastStep(BookingStep.HECHA, BookingAction.CAMBIAR);
        assertThat(agenda.find(AgendaFixtures.CENTRO, first)).get().extracting(Appointment::interval)
                .isEqualTo(new Interval(at(TUESDAY.plusDays(1), 18, 0), at(TUESDAY.plusDays(1), 18, 30)));
        // La propuesta de cancelar era de la cita antes del cambio, que sigue siendo la misma cita: vale.
        tap(LUCIA, cancel.buttons().getFirst().id());
        assertLastStep(BookingStep.HECHA, BookingAction.CANCELAR);
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).isEmpty();
        assertThat(agenda.find(AgendaFixtures.CENTRO, first)).get().extracting(Appointment::status).isEqualTo(Appointment.Status.CANCELLED);
    }

    @Test
    void conVariasCitasCancelaLaDelDiaQueDiceOEnsenaLaLista() {
        business = AgendaFixtures.business(AgendaFixtures.barberiaCentro(Set.of(), 5, 5));
        book(LUCIA, "s01", 10, 30);
        book(LUCIA, "s04", 12, 0);
        Buttons wednesday = buttons(tap(LUCIA, "v1|hora|s04|2026-10-28T1200"));
        tap(LUCIA, wednesday.buttons().getFirst().id());

        assertThat(buttons(text(LUCIA, "Cancela mi cita del miércoles")).body()).contains("Miércoles 28 de octubre, a las 12:00");
        assertLastStep(BookingStep.PROPUESTA, BookingAction.CANCELAR);
        assertThat(list(text(LUCIA, "Cancela mi cita del martes")).rows()).hasSize(3);
        assertThat(list(text(LUCIA, "Cancela mi cita")).rows()).hasSize(3);
        assertThat(list(text(LUCIA, "Cámbiala al jueves a las 6")).body()).startsWith("Tus citas pendientes.");
    }

    /** I5 por texto: ninguna frase tiene efecto, ni la de una hora libre ni «cancélala» ni «sí, resérvala». */
    @Test
    void ningunaFraseTocaLaAgenda() {
        book(LUCIA, "s01", 10, 30);
        List<Appointment> before = agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant());

        for (String phrase : List.of("¿Tienes hueco mañana a las 5 para un corte?", "Sí", "Cancélala", "sí, resérvala",
                "Cámbiala al miércoles a las 6", "Sí, cámbiala", "Vale", "Cancela mi cita del martes", "confirmo",
                "Reserva barba el miércoles a las 12", "Ok, reservado")) {
            text(LUCIA, phrase);
        }

        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).isEqualTo(before);
        assertThat(agenda.busy(AgendaFixtures.CENTRO, "p01", new Interval(at(TUESDAY, 0, 0), at(TUESDAY.plusDays(2), 0, 0))))
                .hasSize(1);
    }

    /** I5: nada tiene efecto sin la pulsación del botón de una propuesta vigente del mismo contacto. */
    @Test
    void sinLaPulsacionDelMismoContactoNoSeTocaLaAgenda() {
        Buttons summary = proposeTuesday(LUCIA, "s01", 10, 30);
        String confirm = summary.buttons().getFirst().id();

        // Escribe «sí» en vez de pulsar: se le vuelve a dar el resumen, sin reservar.
        Buttons again = buttons(text(LUCIA, "Sí"));
        assertThat(again.body()).startsWith("Para confirmarla, pulsa «Reservar» aquí debajo.");
        assertThat(again.buttons().getFirst().id()).isEqualTo(confirm);
        // Otro contacto con el id de la propuesta, o un id inventado.
        assertThat(text(tap(PEDRO, confirm)).body()).isEqualTo("Esa opción ya no vale. Escribe «cita» para empezar de nuevo.");
        for (String invented : List.of("v1|ok|AAAAAAAAAAAAAAAAAAAAAA", "v1|ok|corto", "reservar todo")) {
            text(tap(LUCIA, invented));
            assertLastStep(BookingStep.NO_VALIDA);
        }
        // El botón de confirmar solo vale como botón: como fila de lista no sale de ningún menú del asistente.
        text(service().onChoice(business, LUCIA, new Choice(confirm, Choice.Source.LIST), ref()).orElseThrow());
        assertLastStep(BookingStep.NO_VALIDA);
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).isEmpty();
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, PEDRO, clock.instant())).isEmpty();
        assertThat(proposals.find(confirm.substring("v1|ok|".length())).orElseThrow().state()).isEqualTo(Proposal.State.PROPOSED);

        // Pasados 15 minutos, caducada: las horas de ese día otra vez, sin reservar.
        clock.advance(Duration.ofMinutes(15));
        ListMenu expired = list(tap(LUCIA, confirm));
        assertThat(expired.body()).startsWith("Esa propuesta ha caducado.");
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).isEmpty();
        assertThat(text(LUCIA, "sí")).as("caducada, el «sí» pasa a la IA").isEmpty();
    }

    @Test
    void diceQueNoYNoSeReserva() {
        Buttons summary = proposeTuesday(LUCIA, "s01", 10, 30);

        assertThat(text(tap(LUCIA, summary.buttons().getLast().id())).body())
                .isEqualTo("Vale, no reservo nada. Si cambias de idea, escribe «cita».");
        assertThat(list(tap(LUCIA, summary.buttons().getFirst().id())).body()).as("ya descartada: no reserva")
                .startsWith("Esa propuesta ya no vale.");
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).isEmpty();
    }

    /** I6: la misma pulsación dos veces, un solo efecto y un solo mensaje. */
    @Test
    void laDoblePulsacionDejaUnaSolaCitaYUnSoloMensaje() {
        String confirm = proposeTuesday(LUCIA, "s01", 10, 30).buttons().getFirst().id();

        Reply first = tap(LUCIA, confirm);
        Reply second = tap(LUCIA, confirm);

        assertThat(first.message()).isInstanceOf(Text.class);
        assertThat(second.message()).isNull();
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).hasSize(1);
        assertThat(telemetry.of(Booking.class).getLast().step()).isEqualTo(BookingStep.DUPLICADA);
    }

    @Test
    void siElHuecoSeOcupaEntreLaPropuestaYLaPulsacionNoSeReservaEncima() {
        String lucia = proposeTuesday(LUCIA, "s01", 10, 30).buttons().getFirst().id();
        String pedro = proposeTuesday(PEDRO, "s02", 10, 15).buttons().getFirst().id();

        tap(PEDRO, pedro);
        assertLastStep(BookingStep.HECHA, BookingAction.RESERVAR);
        ListMenu taken = list(tap(LUCIA, lucia));

        assertThat(taken.body()).startsWith("Esa hora se acaba de ocupar.\n\nCorte caballero, martes 27 de octubre.");
        // Pedro ocupa de 10:15 a 10:55: lo primero libre para 30 min es a las 11:00.
        assertThat(taken.rows()).extracting(OutgoingMessage.Row::title).startsWith("11:00")
                .doesNotContain("10:00", "10:15", "10:30", "10:45");
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).isEmpty();
        assertThat(proposals.find(lucia.substring(6)).orElseThrow().state()).isEqualTo(Proposal.State.TAKEN);
    }

    @Test
    void unaHoraQueYaNoEstaLibreNoLlegaAPropuesta() {
        proposeTuesday(PEDRO, "s01", 10, 30);
        tap(PEDRO, proposeTuesday(PEDRO, "s01", 10, 30).buttons().getFirst().id());

        ListMenu hours = list(tap(LUCIA, "v1|hora|s01|2026-10-27T1030"));
        ListMenu past = list(tap(LUCIA, "v1|hora|s01|2026-10-26T0930"));
        ListMenu outOfHours = list(tap(LUCIA, "v1|hora|s01|2026-10-27T1410"));
        ListMenu beyond = list(tap(LUCIA, "v1|hora|s01|2026-11-20T1000"));

        assertThat(hours.body()).startsWith("Esa hora ya no está libre.");
        assertThat(past.body()).startsWith("Esa hora ya no está libre.");
        assertThat(outOfHours.body()).startsWith("Esa hora ya no está libre.");
        assertThat(beyond.body()).startsWith("Esa fecha ya no se puede elegir.");
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).isEmpty();
    }

    /** I4: sin una relectura que cuadre no hay «Hecho», y el negocio se entera. */
    @Test
    void sinRelecturaQueCuadreNoHayHecho() {
        InMemoryAgenda real = new InMemoryAgenda();
        agenda = new LyingAgenda(real);
        String confirm = proposeTuesday(LUCIA, "s01", 10, 30).buttons().getFirst().id();

        Text reply = text(tap(LUCIA, confirm));

        assertThat(reply.body()).isEqualTo("No he podido comprobar que tu cita haya quedado reservada. Te escriben desde"
                + " Barbería Centro en cuanto puedan.");
        assertThat(notices).singleElement().isEqualTo(new BusinessNotice.BookingUnverified(LUCIA.pseudonym(), false));
        assertThat(questions.pending(AgendaFixtures.CENTRO)).as("sin correo no hay panel").isEmpty();
        assertThat(proposals.find(confirm.substring(6)).orElseThrow().state()).isEqualTo(Proposal.State.UNVERIFIED);
        assertThat(telemetry.of(Booking.class)).extracting(Booking::step).doesNotContain(BookingStep.HECHA);
    }

    /**
     * Al cliente se le dice que se lo confirma el negocio: con panel (un negocio con correo), queda como consulta para
     * que un negocio sin app pueda escribirle, y el aviso lo sabe (21/11/2026).
     */
    @Test
    void laCitaSinComprobarQuedaEnElPanelDeUnNegocioConCorreo() {
        Business plain = business;
        business = new Business(plain.id(), plain.name(), plain.phoneNumberId(), plain.instructions(), plain.fallbackReply(),
                "centro@negocio.example", null, plain.agenda());
        agenda = new LyingAgenda(new InMemoryAgenda());
        String confirm = proposeTuesday(LUCIA, "s01", 10, 30).buttons().getFirst().id();

        tap(LUCIA, confirm);

        assertThat(notices).singleElement().isEqualTo(new BusinessNotice.BookingUnverified(LUCIA.pseudonym(), true));
        assertThat(questions.pending(AgendaFixtures.CENTRO)).singleElement().satisfies(question -> {
            assertThat(question.phone()).isEqualTo(LUCIA.phone());
            assertThat(question.contact()).isEqualTo(LUCIA.pseudonym());
        });
    }

    /** Se corta tras escribir y antes del «Hecho»: otra pulsación pasado el plazo lo termina sin duplicar. */
    @Test
    void unCorteAMitadSeRepiteSinDuplicar() {
        InMemoryAgenda real = new InMemoryAgenda();
        FailingOnceAgenda failing = new FailingOnceAgenda(real);
        agenda = failing;
        String confirm = proposeTuesday(LUCIA, "s01", 10, 30).buttons().getFirst().id();

        assertThatThrownBy(() -> tap(LUCIA, confirm)).isInstanceOf(IllegalStateException.class);
        assertThat(real.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).as("la cita ya estaba escrita").hasSize(1);
        assertThat(tap(LUCIA, confirm).message()).as("dentro del plazo, otra pulsación espera").isNull();

        clock.advance(BookingService.LEASE);
        tap(LUCIA, confirm);

        assertLastStep(BookingStep.HECHA, BookingAction.RESERVAR);
        assertThat(real.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).hasSize(1);
    }

    /** Las frases de ejemplo de la confirmación funcionan tal cual: llevan al resumen del cambio y a confirmar la cancelación. */
    @Test
    void losEjemplosDeLaConfirmacionFuncionan() {
        Text done = text(tap(LUCIA, proposeTuesday(LUCIA, "s01", 10, 30).buttons().getFirst().id()));
        List<String> examples = new ArrayList<>();
        Matcher quoted = Pattern.compile("«([^»]+)»").matcher(done.body());
        while (quoted.find()) {
            examples.add(quoted.group(1));
        }
        assertThat(examples).containsExactly("cámbiala al martes a las 6", "cancélala");

        assertThat(buttons(text(LUCIA, examples.get(0))).body()).contains("Ahora: martes 27 de octubre, a las 18:00");
        assertLastStep(BookingStep.PROPUESTA, BookingAction.CAMBIAR);
        buttons(text(LUCIA, examples.get(1)));
        assertLastStep(BookingStep.PROPUESTA, BookingAction.CANCELAR);
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).as("sin pulsar, nada cambia").singleElement()
                .satisfies(a -> assertThat(a.interval()).isEqualTo(new Interval(at(TUESDAY, 10, 30), at(TUESDAY, 11, 0))));
    }

    @Test
    void cambiaSuCitaInclusoAUnaHoraQueSeSolapaConLaPropia() {
        book(LUCIA, "s01", 10, 30);

        ListMenu days = list(text(LUCIA, "Necesito cambiar la hora de mi cita"));
        assertThat(days.body()).isEqualTo("Vamos a cambiar tu cita del martes 27 de octubre, a las 10:30. ¿Qué día te viene mejor?");
        ListMenu hours = list(tap(LUCIA, row(days, "Martes 27 de octubre")));
        assertThat(hours.rows()).extracting(OutgoingMessage.Row::title).contains("10:15", "10:30", "10:45");
        Buttons summary = buttons(tap(LUCIA, row(hours, "10:45")));
        assertThat(summary.body()).isEqualTo("""
                Cambio tu cita:

                Antes: martes 27 de octubre, a las 10:30
                Ahora: martes 27 de octubre, a las 10:45
                Corte caballero (30 min, 15 €)

                ¿La cambio?""");

        Text done = text(tap(LUCIA, summary.buttons().getFirst().id()));

        assertThat(done.body()).isEqualTo("¡Listo! Tu cita pasa al martes 27 de octubre, a las 10:45 (Corte caballero)."
                + " Te esperamos.");
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).singleElement()
                .extracting(Appointment::interval).isEqualTo(new Interval(at(TUESDAY, 10, 45), at(TUESDAY, 11, 15)));
        assertThat(agenda.busy(AgendaFixtures.CENTRO, "p01", new Interval(at(TUESDAY, 0, 0), at(TUESDAY, 23, 0)))).hasSize(1);
    }

    @Test
    void cancelaSuCitaConDoblePulsacionYElHuecoQuedaLibre() {
        book(LUCIA, "s01", 10, 30);

        Buttons detail = buttons(text(LUCIA, "¿A qué hora es mi cita?"));
        assertThat(detail.body()).isEqualTo("Tu cita: Corte caballero, martes 27 de octubre, a las 10:30.");
        Buttons confirm = buttons(text(LUCIA, "quiero anular la cita"));
        buttons(tap(LUCIA, detail.buttons().getLast().id()));
        assertLastStep(BookingStep.PROPUESTA, BookingAction.CANCELAR);
        assertThat(confirm.body()).isEqualTo("¿Cancelo tu cita?\n\nCorte caballero\nMartes 27 de octubre, a las 10:30");
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).as("la primera pulsación no cancela").hasSize(1);

        Text done = text(tap(LUCIA, confirm.buttons().getFirst().id()));

        assertThat(done.body()).isEqualTo("Cancelada tu cita del martes 27 de octubre, a las 10:30."
                + " Cuando quieras otra, dime día y hora.");
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).isEmpty();
        assertThat(buttons(text(LUCIA, "mis citas")).body()).isEqualTo("No tengo ninguna cita pendiente a nombre de este número.");
        tap(PEDRO, proposeTuesday(PEDRO, "s01", 10, 30).buttons().getFirst().id());
        assertLastStep(BookingStep.HECHA, BookingAction.RESERVAR);
    }

    @Test
    void laCitaDeOtroNoSeVeNiSeTocaYSeContestaIgualQueSiNoExistiera() {
        String id = book(LUCIA, "s01", 10, 30);

        for (String choice : List.of("v1|cita|" + id, "v1|camb|" + id, "v1|canc|" + id, "v1|cdia|" + id + "|2026-10-28",
                "v1|chora|" + id + "|2026-10-28T1000", "v1|cita|no-existe")) {
            assertThat(text(tap(PEDRO, choice)).body()).as(choice).isEqualTo("Esa opción ya no vale. Escribe «cita» para empezar de nuevo.");
        }
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).singleElement()
                .extracting(Appointment::interval).isEqualTo(new Interval(at(TUESDAY, 10, 30), at(TUESDAY, 11, 0)));
    }

    @Test
    void conDosCitasPendientesNoDejaPedirOtraPeroSiVerlas() {
        book(LUCIA, "s01", 10, 30);
        book(LUCIA, "s04", 12, 0);
        String extra = proposeAnyway(LUCIA);

        Buttons menu = buttons(text(LUCIA, "quiero cita"));
        assertThat(menu.body()).isEqualTo("Tienes 2 citas pendientes. ¿Qué quieres hacer?");
        Buttons limit = buttons(tap(LUCIA, menu.buttons().getFirst().id()));
        assertThat(limit.body()).startsWith("Ya tienes 2 citas pendientes, que es el máximo por WhatsApp.");
        buttons(text(LUCIA, "Un corte el jueves a las 5"));
        assertLastStep(BookingStep.LIMITE_CITAS);
        buttons(tap(LUCIA, "v1|pide|s01|-|-|-|-"));
        assertLastStep(BookingStep.LIMITE_CITAS);
        ListMenu mine = list(tap(LUCIA, menu.buttons().getLast().id()));
        assertThat(mine.rows()).extracting(OutgoingMessage.Row::title).containsExactly("Mar 27 oct, 10:30", "Mar 27 oct, 12:00");
        assertThat(mine.rows()).extracting(OutgoingMessage.Row::description).containsExactly("Corte caballero", "Barba");
        // Una propuesta de antes del tope tampoco pasa al confirmar.
        buttons(tap(LUCIA, extra));
        assertLastStep(BookingStep.LIMITE_CITAS);
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).hasSize(2);
    }

    /** Como mucho 3 reservas o cambios al día; cancelar no cuenta, porque libera el hueco. */
    @Test
    void comoMuchoTresReservasOCambiosAlDiaPeroCancelarSiempre() {
        business = AgendaFixtures.business(AgendaFixtures.barberiaCentro(Set.of(), 5, 3));
        String first = book(LUCIA, "s01", 10, 0);
        book(LUCIA, "s01", 11, 0);
        book(LUCIA, "s01", 12, 0);

        Text limit = text(tap(LUCIA, proposeTuesday(LUCIA, "s01", 13, 0).buttons().getFirst().id()));

        assertThat(limit.body()).startsWith("Por hoy ya has hecho 3 reservas o cambios por WhatsApp");
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).hasSize(3);
        Buttons cancel = buttons(tap(LUCIA, "v1|canc|" + first));
        tap(LUCIA, cancel.buttons().getFirst().id());
        assertLastStep(BookingStep.HECHA, BookingAction.CANCELAR);
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).hasSize(2);
        clock.advance(Duration.ofDays(1));
        tap(LUCIA, proposeTuesday(LUCIA, "s01", 13, 0).buttons().getFirst().id());
        assertLastStep(BookingStep.HECHA, BookingAction.RESERVAR);
    }

    @Test
    void paginaLosDiasYLasHorasSinPasarDeDiezFilas() {
        ListMenu days = list(tap(LUCIA, "v1|dias|s04|2026-10-26"));
        assertThat(days.rows()).hasSize(10);
        assertThat(days.rows().getLast().title()).isEqualTo("Más días");
        ListMenu more = list(tap(LUCIA, days.rows().getLast().id()));
        // 12 días con hueco (el domingo cierra): 9 en la primera página y 3 en la segunda.
        assertThat(more.rows().getFirst().title()).isEqualTo("Jueves 5 de noviembre");
        assertThat(more.rows()).hasSize(3);
        assertThat(more.rows().getLast().title()).as("hasta el horizonte de 14 días").isEqualTo("Sábado 7 de noviembre");

        ListMenu hours = list(tap(LUCIA, "v1|dia|s04|2026-10-27"));
        List<String> all = new ArrayList<>();
        while (true) {
            assertThat(hours.rows()).hasSizeLessThanOrEqualTo(10);
            hours.rows().stream().map(OutgoingMessage.Row::title).filter(t -> !t.equals("Más horas")).forEach(all::add);
            if (!hours.rows().getLast().title().equals("Más horas")) {
                break;
            }
            hours = list(tap(LUCIA, hours.rows().getLast().id()));
        }
        // Barba, 15 min, cada 15: de 10:00 a 13:45 y de 15:30 a 19:45.
        assertThat(all).hasSize(16 + 18).startsWith("10:00").endsWith("19:45").doesNotContain("14:00", "15:15");
    }

    @Test
    void sinHuecosEnElHorizonteLoDiceSinLista() {
        business = AgendaFixtures.business(AgendaFixtures.barberiaCentro(datesFrom(LocalDate.of(2026, 10, 26), 14), 2, 3));

        Text none = text(tap(LUCIA, "v1|dias|s01|2026-10-26"));

        assertThat(none.body()).isEqualTo("Ahora mismo no queda ningún hueco libre para Corte caballero en los próximos 14 días."
                + " Si quieres, pregúntanos por aquí y te contestan desde Barbería Centro.");
    }

    @Test
    void siLaIaAfirmaUnaCitaSaleElMenuEnSuLugar() {
        Optional<Reply> guarded = service().onAiReply(business, LUCIA, "¡Hecho! Te he reservado el jueves a las 17:00.", ref());
        Optional<Reply> fine = service().onAiReply(business, LUCIA, "El corte de caballero cuesta 15 €.", ref());

        assertThat(guarded).get().extracting(Reply::message).isInstanceOf(ListMenu.class);
        assertThat(telemetry.of(Booking.class).getLast().entry()).isEqualTo(BookingEntry.GUARDA_IA);
        assertThat(fine).isEmpty();
    }

    @Test
    void sinAgendaNoHaceNada() {
        business = new Business(new BusinessId("estudio-nora"), "Estudio Nora", "1", "Eres el asistente.", "Luego te escribimos.");

        assertThat(service().onText(business, LUCIA, "quiero cita", clock.instant(), ref())).isEmpty();
        assertThat(service().onChoice(business, LUCIA, new Choice("v1|menu|pedir", Choice.Source.BUTTON), ref())).isEmpty();
        assertThat(service().onAiReply(business, LUCIA, "Te he reservado", ref())).isEmpty();
    }

    @Test
    void unTextoQueNoEsDeCitaLoContestaLaIa() {
        assertThat(text(LUCIA, "¿Cuánto cuesta un corte?")).isEmpty();
        assertThat(text(LUCIA, "¿A qué hora cerráis el sábado?")).isEmpty();
    }

    /** Todos los menús de un año entero caben en los límites de Meta (los comprueba OutgoingMessage al construirse). */
    @Test
    void losMenusDeUnAnoEnteroCabenEnLosLimitesDeMeta() {
        for (int day = 0; day < 365; day += 3) {
            clock.advance(Duration.ofDays(3));
            for (String phrase : List.of("Corte y barba el miércoles a las 5", "mechas el sábado a última hora",
                    "color pasado mañana por la mañana", "cita el 30 a las 10", "barba mañana a las 2")) {
                text(LUCIA, phrase);
            }
            for (String service : List.of("s01", "s02", "s05")) {
                Reply days = tap(LUCIA, "v1|dias|" + service + "|" + LocalDate.ofInstant(clock.instant(), MADRID));
                if (days.message() instanceof ListMenu list) {
                    list(tap(LUCIA, list.rows().getFirst().id()));
                }
            }
        }
    }

    // Ayudas.

    private Buttons proposeTuesday(AgendaCustomer customer, String service, int hour, int minute) {
        return buttons(tap(customer, "v1|hora|%s|2026-10-27T%02d%02d".formatted(service, hour, minute)));
    }

    /** Una propuesta guardada antes de llegar al tope, para ver que el tope se mira también al confirmar. */
    private String proposeAnyway(AgendaCustomer customer) {
        String id = "BBBBBBBBBBBBBBBBBBBBBB";
        proposals.create(new Proposal(id, AgendaFixtures.CENTRO, customer.pseudonym(), Proposal.Kind.BOOK, "s01",
                new Interval(at(TUESDAY, 17, 0), at(TUESDAY, 17, 30)), null, clock.instant(),
                clock.instant().plus(Duration.ofMinutes(15)), Proposal.State.PROPOSED, null));
        return "v1|ok|" + id;
    }

    private String book(AgendaCustomer customer, String service, int hour, int minute) {
        Buttons summary = proposeTuesday(customer, service, hour, minute);
        tap(customer, summary.buttons().getFirst().id());
        assertLastStep(BookingStep.HECHA, BookingAction.RESERVAR);
        LocalDateTime start = TUESDAY.atTime(hour, minute);
        return agenda.upcoming(AgendaFixtures.CENTRO, customer, clock.instant()).stream()
                .filter(a -> LocalDateTime.ofInstant(a.interval().start(), MADRID).equals(start))
                .findFirst().orElseThrow().id();
    }

    /**
     * El último paso de la cita, por su evento: así se comprueba que se reservó, se propuso o se rechazó sin depender
     * de la frase. La frase exacta de cada mensaje la comprueba un solo test (docs/agenda-citas.md, sección 12).
     */
    private void assertLastStep(BookingStep step, BookingAction action) {
        assertThat(telemetry.of(Booking.class).getLast()).satisfies(e -> {
            assertThat(e.step()).as("paso").isEqualTo(step);
            assertThat(e.action()).as("acción").isEqualTo(action);
        });
    }

    private void assertLastStep(BookingStep step) {
        assertThat(telemetry.of(Booking.class).getLast().step()).as("paso").isEqualTo(step);
    }

    // T4: varios profesionales, el aviso al negocio y los servicios paginados.

    private static final Interval TUESDAY_10 = new Interval(at(TUESDAY, 10, 0), at(TUESDAY, 10, 30));

    /** Con Marc ocupado a las 10:00, el hueco sigue libre porque lo tiene Laura, y la cita va con ella. */
    @Test
    void conDosProfesionalesElHuecoEstaLibreSiLoTieneAlgunoYLaCitaVaAlPrimeroLibre() {
        business = AgendaFixtures.business(AgendaFixtures.withProfessionals());
        agenda.book("k00000000000000000001", AgendaFixtures.CENTRO, "p01", "s01", TUESDAY_10, PEDRO);

        Buttons summary = buttons(text(LUCIA, "¿Tenéis hueco el martes a las 10 para cortarme?"));
        assertThat(summary.body()).startsWith("Corte caballero (30 min, 15 €)\nMartes 27 de octubre, a las 10:00\n");
        Text done = text(tap(LUCIA, summary.buttons().getFirst().id()));

        assertThat(done.body()).contains("Martes 27 de octubre, a las 10:00 con Laura");
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).singleElement()
                .satisfies(a -> assertThat(a.professional()).isEqualTo("p02"));
        assertThat(notices).singleElement().isInstanceOfSatisfying(BusinessNotice.AppointmentChanged.class, n -> {
            assertThat(n.change()).isEqualTo(BusinessNotice.AppointmentChanged.Change.NUEVA);
            assertThat(n.ownerSubject()).isEqualTo("Cita nueva por WhatsApp: Martes 27 de octubre, a las 10:00");
            assertThat(n.ownerText()).contains("Corte caballero").contains("Con Laura").doesNotContain("34600");
        });
    }

    /** «Con Marc»: solo cuentan sus huecos, y la cita es suya aunque Laura esté libre antes. */
    @Test
    void conMarcSoloCuentanLosHuecosDeMarc() {
        business = AgendaFixtures.business(AgendaFixtures.withProfessionals());
        agenda.book("k00000000000000000001", AgendaFixtures.CENTRO, "p01", "s01", TUESDAY_10, PEDRO);

        Buttons suggestion = buttons(text(LUCIA, "corte el martes a las 10 con Marc"));
        assertThat(suggestion.body()).isEqualTo("Corte caballero con Marc, martes 27 de octubre. A las 10:00 no tengo hueco; lo más cerca:");
        assertThat(suggestion.buttons()).extracting(OutgoingMessage.Button::title).containsExactly("10:30", "10:45", "Otras horas");

        Buttons summary = buttons(tap(LUCIA, suggestion.buttons().getFirst().id()));
        assertThat(summary.body()).contains("Martes 27 de octubre, a las 10:30 con Marc");
        Text done = text(tap(LUCIA, summary.buttons().getFirst().id()));

        assertThat(done.body()).contains("a las 10:30 con Marc");
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, LUCIA, clock.instant())).singleElement()
                .satisfies(a -> assertThat(a.professional()).isEqualTo("p01"));
    }

    /** Con un solo profesional no se nombra a nadie y la ficha de CENTRO sigue igual que antes. */
    @Test
    void conUnSoloProfesionalNoSeNombraANadie() {
        Buttons summary = buttons(text(LUCIA, "corte el martes a las 10 con Marc"));

        assertThat(summary.body()).doesNotContain(" con ");
        assertThat(text(tap(LUCIA, summary.buttons().getFirst().id())).body()).doesNotContain(" con ");
    }

    @Test
    void cancelarAvisaAlNegocio() {
        Buttons summary = buttons(text(LUCIA, "corte el martes a las 10"));
        tap(LUCIA, summary.buttons().getFirst().id());
        Buttons cancel = buttons(text(LUCIA, "cancélala"));
        tap(LUCIA, cancel.buttons().getFirst().id());

        assertThat(notices).extracting(n -> ((BusinessNotice.AppointmentChanged) n).change())
                .containsExactly(BusinessNotice.AppointmentChanged.Change.NUEVA, BusinessNotice.AppointmentChanged.Change.CANCELADA);
        assertThat(notices.getLast().ownerText()).contains("El hueco queda libre.");
    }

    /** Doce servicios: nueve y «Más servicios»; la segunda página, los tres que faltan. */
    @Test
    void masDeNueveServiciosVanEnDosPaginas() {
        List<BookableService> twelve = new ArrayList<>();
        for (int i = 1; i <= 12; i++) {
            twelve.add(new BookableService("s%02d".formatted(i), "Servicio " + i, Duration.ofMinutes(30), BigDecimal.TEN));
        }
        business = AgendaFixtures.business(AgendaFixtures.withServices(twelve));

        ListMenu first = list(text(LUCIA, "quiero cita"));
        assertThat(first.rows()).hasSize(10);
        assertThat(first.rows().getLast().title()).isEqualTo("Más servicios");
        assertThat(first.rows().getLast().description()).isEqualTo("3 más");

        ListMenu second = list(tap(LUCIA, first.rows().getLast().id()));
        assertThat(second.rows()).extracting(OutgoingMessage.Row::title).containsExactly("Servicio 10", "Servicio 11", "Servicio 12");
    }

    private Optional<OutgoingMessage> text(AgendaCustomer customer, String text) {
        return service().onText(business, customer, text, clock.instant(), ref()).map(Reply::message);
    }

    private Reply tap(AgendaCustomer customer, String id) {
        Choice.Source source = id.startsWith("v1|ok|") || id.startsWith("v1|no|") ? Choice.Source.BUTTON : Choice.Source.LIST;
        return service().onChoice(business, customer, new Choice(id, source), ref()).orElseThrow();
    }

    private BookingService service() {
        return new BookingService(agenda, proposals, usage, (b, notice) -> notices.add(notice), consents, telemetry, clock, MADRID,
                questions);
    }

    private String ref() {
        return "v1:%022d".formatted(++refs);
    }

    private static String row(ListMenu list, String title) {
        return list.rows().stream().filter(r -> r.title().equals(title)).findFirst().orElseThrow().id();
    }

    private static ListMenu list(Reply reply) {
        return (ListMenu) reply.message();
    }

    private static ListMenu list(Optional<OutgoingMessage> message) {
        return (ListMenu) message.orElseThrow();
    }

    private static Buttons buttons(Reply reply) {
        return (Buttons) reply.message();
    }

    private static Buttons buttons(Optional<OutgoingMessage> message) {
        return (Buttons) message.orElseThrow();
    }

    private static Text text(Reply reply) {
        return (Text) reply.message();
    }

    private static Set<LocalDate> datesFrom(LocalDate first, int days) {
        return first.datesUntil(first.plusDays(days)).collect(java.util.stream.Collectors.toSet());
    }

    private static Instant at(LocalDate date, int hour, int minute) {
        return ZonedDateTime.of(date, LocalTime.of(hour, minute), MADRID).toInstant();
    }

    private static AgendaCustomer customer(String phone, String pseudonym) {
        return new AgendaCustomer(new ContactPseudonym(pseudonym), new ContactId(phone));
    }

    /** Escribe bien, pero al releer devuelve la cita media hora más tarde. */
    private static final class LyingAgenda extends DelegatingAgenda {

        LyingAgenda(AgendaPort real) {
            super(real);
        }

        @Override
        public Optional<Appointment> find(BusinessId business, String appointmentId) {
            return super.find(business, appointmentId).map(a -> new Appointment(a.id(), a.business(), a.professional(),
                    a.service(), new Interval(a.interval().start().plusSeconds(1800), a.interval().end().plusSeconds(1800)),
                    a.owner(), a.status(), a.byAssistant()));
        }
    }

    /** La primera relectura falla: como si la instancia cayera justo después de escribir. */
    private static final class FailingOnceAgenda extends DelegatingAgenda {

        private boolean failed;

        FailingOnceAgenda(AgendaPort real) {
            super(real);
        }

        @Override
        public Optional<Appointment> find(BusinessId business, String appointmentId) {
            if (!failed) {
                failed = true;
                throw new IllegalStateException("corte simulado");
            }
            return super.find(business, appointmentId);
        }
    }

    private static class DelegatingAgenda implements AgendaPort {

        private final AgendaPort real;

        DelegatingAgenda(AgendaPort real) {
            this.real = real;
        }

        @Override
        public List<BusyInterval> busy(BusinessId business, String professional, Interval span) {
            return real.busy(business, professional, span);
        }

        @Override
        public List<Appointment> upcoming(BusinessId business, AgendaCustomer customer, Instant from) {
            return real.upcoming(business, customer, from);
        }

        @Override
        public Optional<Appointment> find(BusinessId business, String appointmentId) {
            return real.find(business, appointmentId);
        }

        @Override
        public BookResult book(String key, BusinessId business, String professional, String service, Interval interval,
                AgendaCustomer customer) {
            return real.book(key, business, professional, service, interval, customer);
        }

        @Override
        public List<AppointmentContact> startingBetween(Instant from, Instant to) {
            return real.startingBetween(from, to);
        }

        @Override
        public RescheduleResult reschedule(String key, BusinessId business, String appointmentId, Interval interval,
                AgendaCustomer customer) {
            return real.reschedule(key, business, appointmentId, interval, customer);
        }

        @Override
        public CancelResult cancel(String key, BusinessId business, String appointmentId, AgendaCustomer customer) {
            return real.cancel(key, business, appointmentId, customer);
        }

        @Override
        public List<com.pablocoviza.assistant.domain.agenda.ListedAppointment> appointmentsOf(BusinessId business, Instant from, Instant to) {
            return real.appointmentsOf(business, from, to);
        }

        @Override
        public com.pablocoviza.assistant.domain.agenda.AgendaBlock block(String key, BusinessId business, String professional,
                Interval interval, com.pablocoviza.assistant.domain.agenda.AgendaBlock.Reason reason) {
            return real.block(key, business, professional, interval, reason);
        }

        @Override
        public boolean unblock(BusinessId business, String blockId) {
            return real.unblock(business, blockId);
        }

        @Override
        public List<com.pablocoviza.assistant.domain.agenda.AgendaBlock> blocksOf(BusinessId business, Instant from, Instant to) {
            return real.blocksOf(business, from, to);
        }
    }

    /**
     * Con recordatorios en la ficha, el «¡Listo!» pide el permiso una sola vez y la respuesta se guarda con la
     * versión del texto; BAJA lo quita (docs/recordatorios.md).
     */
    @Test
    void conRecordatoriosElListoPideElPermisoUnaVez() {
        business = AgendaFixtures.business(AgendaFixtures.barberiaCentro(Set.of(), 5, 5)
                .withReminders(new ReminderSettings("recordatorio_cita_v1", null)));

        Buttons done = buttons(tap(LUCIA, proposeTuesday(LUCIA, "s01", 10, 30).buttons().getFirst().id()));
        assertThat(done.body()).startsWith("¡Listo! Te esperamos:").endsWith(BookingService.CONSENT_QUESTION);
        assertThat(done.buttons()).extracting(OutgoingMessage.Button::title).containsExactly("Sí, recuérdamelo", "No hace falta");
        assertLastStep(BookingStep.HECHA, BookingAction.RESERVAR);

        Text yes = text(tap(LUCIA, done.buttons().getFirst().id()));
        assertThat(yes.body()).startsWith("Hecho: te escribo el día antes");
        assertThat(consents.consent(AgendaFixtures.CENTRO, LUCIA.pseudonym()))
                .contains(new ReminderConsent(true, BookingService.CONSENT_TEXT_VERSION, clock.instant()));
        assertLastStep(BookingStep.PERMISO);

        Text second = text(tap(LUCIA, proposeTuesday(LUCIA, "s01", 12, 0).buttons().getFirst().id()));
        assertThat(second.body()).as("la segunda cita ya no pregunta").startsWith("¡Listo!");

        assertThat(text(LUCIA, "BAJA")).map(OutgoingMessage::body).contains("Hecho: no te mando más recordatorios.");
        assertThat(consents.consent(AgendaFixtures.CENTRO, LUCIA.pseudonym())).map(ReminderConsent::reminders).contains(false);
        assertLastStep(BookingStep.PERMISO);

        business = AgendaFixtures.business(AgendaFixtures.barberiaCentro(Set.of(), 5, 5));
        assertThat(text(LUCIA, "BAJA")).as("sin recordatorios en la ficha, BAJA no es de la cita").isEmpty();
    }

    /** «Allí estaré» en el recordatorio (botón de plantilla): se agradece y se apunta como paso asiste. */
    @Test
    void alliEstareEnElRecordatorioAgradeceYSeApunta() {
        business = AgendaFixtures.business(AgendaFixtures.barberiaCentro().withReminders(new ReminderSettings("recordatorio_cita_v1", null)));
        consents.record(AgendaFixtures.CENTRO, LUCIA.pseudonym(), new ReminderConsent(true, "v1", clock.instant()));
        String id = book(LUCIA, "s01", 10, 30);

        Reply reply = service().onChoice(business, LUCIA, new Choice(new BookingChoice.Attend(id).id(), Choice.Source.TEMPLATE), ref())
                .orElseThrow();

        assertThat(text(reply).body()).isEqualTo("Gracias. Te esperamos el martes 27 de octubre, a las 10:30.");
        Booking last = telemetry.of(Booking.class).getLast();
        assertThat(last.step()).isEqualTo(BookingStep.ASISTE);
        assertThat(last.entry()).isEqualTo(BookingEntry.PLANTILLA);
        assertThat(last.service()).isEqualTo("s01");
        assertThat(last.action()).isNull();

        Reply other = service().onChoice(business, PEDRO, new Choice(new BookingChoice.Attend(id).id(), Choice.Source.TEMPLATE), ref())
                .orElseThrow();
        assertThat(text(other).body()).as("la cita de otro, como si no existiera").startsWith("Esa opción ya no vale");
    }
}
