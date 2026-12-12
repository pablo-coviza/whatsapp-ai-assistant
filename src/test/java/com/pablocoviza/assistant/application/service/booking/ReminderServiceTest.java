package com.pablocoviza.assistant.application.service.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.pablocoviza.assistant.application.port.out.AgendaPort.BookResult;
import com.pablocoviza.assistant.application.port.out.WhatsAppSendException;
import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Reminder;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.ReminderResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.ReminderVia;
import com.pablocoviza.assistant.domain.agenda.AgendaCustomer;
import com.pablocoviza.assistant.domain.agenda.Appointment;
import com.pablocoviza.assistant.domain.agenda.Interval;
import com.pablocoviza.assistant.domain.agenda.ReminderSettings;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.OutgoingMessage;
import com.pablocoviza.assistant.domain.model.OutgoingMessage.Buttons;
import com.pablocoviza.assistant.domain.model.ReminderConsent;
import com.pablocoviza.assistant.domain.model.TemplateMessage;
import com.pablocoviza.assistant.driven.memory.ConfiguredBusinessRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryAgenda;
import com.pablocoviza.assistant.driven.memory.InMemoryConsentRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryContactActivityRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryUsageRepository;
import com.pablocoviza.assistant.support.AgendaFixtures;
import com.pablocoviza.assistant.support.FakeTelemetry;
import com.pablocoviza.assistant.support.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Los recordatorios de punta a punta con la agenda en memoria y un reloj que se mueve (docs/recordatorios.md):
 * la cita del martes 27/10/2026 a las 10:00 de Madrid, pedida el lunes a las 9:00; el recordatorio, el lunes a
 * las 18:00 (CET, 17:00Z).
 */
class ReminderServiceTest {

    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    private static final Instant MONDAY_09 = Instant.parse("2026-10-26T08:00:00Z");
    private static final Instant MONDAY_18 = Instant.parse("2026-10-26T17:00:00Z");
    private static final Instant TUESDAY_10 = ZonedDateTime.of(2026, 10, 27, 10, 0, 0, 0, MADRID).toInstant();
    private static final AgendaCustomer LUCIA = new AgendaCustomer(new ContactPseudonym("Q2f9xT_k3LmZ0aB7c-RwYe"),
            new ContactId("34600000001"));
    private static final AgendaCustomer MARTA = new AgendaCustomer(new ContactPseudonym("Z9yX8wV7uT6sR5qP4oN3mL"),
            new ContactId("34600000002"));
    private static final ReminderSettings REMINDERS = new ReminderSettings("recordatorio_cita_v1", "es_ES");

    private final MutableClock clock = new MutableClock(MONDAY_09, MADRID);
    private final InMemoryAgenda agenda = new InMemoryAgenda(clock);
    private final Set<ContactPseudonym> unreadableActivity = new HashSet<>();
    private final Set<ContactPseudonym> unreadableConsent = new HashSet<>();
    private final InMemoryConsentRepository consents = new InMemoryConsentRepository() {
        @Override
        public Optional<ReminderConsent> consent(BusinessId business, ContactPseudonym contact) {
            if (unreadableConsent.contains(contact)) {
                throw new IllegalStateException("Firestore no contesta");
            }
            return super.consent(business, contact);
        }
    };
    private final InMemoryContactActivityRepository activity = new InMemoryContactActivityRepository() {
        @Override
        public Optional<Instant> lastInboundAt(BusinessId business, ContactPseudonym contact) {
            if (unreadableActivity.contains(contact)) {
                throw new IllegalStateException("Firestore no contesta");
            }
            return super.lastInboundAt(business, contact);
        }
    };
    private final InMemoryUsageRepository usage = new InMemoryUsageRepository();
    private final FakeTelemetry telemetry = new FakeTelemetry();
    private final List<Object> sent = new ArrayList<>();
    private final List<ContactId> recipients = new ArrayList<>();
    private WhatsAppSendException failure;
    private Business business = AgendaFixtures.business(AgendaFixtures.barberiaCentro().withReminders(REMINDERS));

    private final WhatsAppSender sender = new WhatsAppSender() {
        @Override
        public Optional<String> sendText(Business business, ContactId to, String text) {
            throw new IllegalStateException("un recordatorio nunca es un texto suelto");
        }

        @Override
        public Optional<String> sendInteractive(Business business, ContactId to, OutgoingMessage message) {
            return deliver(to, message);
        }

        @Override
        public Optional<String> sendTemplate(Business business, ContactId to, TemplateMessage template) {
            return deliver(to, template);
        }

        private Optional<String> deliver(ContactId to, Object message) {
            assertThat(to).isIn(LUCIA.phone(), MARTA.phone());
            recipients.add(to);
            if (failure != null) {
                throw failure;
            }
            sent.add(message);
            return Optional.of("wamid.recordatorio");
        }
    };

    @Test
    void sinPermisoNoSaleNada() {
        book(TUESDAY_10);
        clock.set(MONDAY_18);

        assertThat(service().tick()).isEqualTo(new ReminderService.Result(0, 0));
        assertThat(sent).isEmpty();
        assertThat(telemetry.of(Reminder.class)).isEmpty();
    }

    @Test
    void conPermisoYLaVentanaCerradaVaConLaPlantillaDelNegocio() {
        String id = book(TUESDAY_10);
        allow();
        clock.set(MONDAY_18);

        assertThat(service().tick()).isEqualTo(new ReminderService.Result(1, 0));

        assertThat(sent).singleElement().isEqualTo(new TemplateMessage("recordatorio_cita_v1", "es_ES",
                List.of("Corte caballero", "martes 27 de octubre", "10:00"),
                List.of("v1|asiste|" + id, "v1|camb|" + id, "v1|canc|" + id)));
        assertThat(telemetry.of(Reminder.class)).singleElement()
                .isEqualTo(new Reminder(AgendaFixtures.CENTRO, LUCIA.pseudonym(), ReminderVia.PLANTILLA, ReminderResult.ENVIADO, null, 960));
    }

    @Test
    void conLaVentanaAbiertaVaComoMensajeLibreConLosMismosBotones() {
        String id = book(TUESDAY_10);
        allow();
        activity.touch(AgendaFixtures.CENTRO, LUCIA.pseudonym(), MONDAY_18.minus(Duration.ofHours(23)));
        clock.set(MONDAY_18);

        service().tick();

        assertThat(sent).singleElement().isInstanceOf(Buttons.class);
        Buttons message = (Buttons) sent.getFirst();
        assertThat(message.body()).isEqualTo("""
                Hola. Te recordamos tu cita de mañana en Barbería Centro: Corte caballero el martes 27 de octubre a las 10:00.

                Si no puedes venir, avísanos con los botones de abajo. Responde BAJA para no recibir más recordatorios.""");
        assertThat(message.buttons()).extracting(OutgoingMessage.Button::title)
                .containsExactly("Allí estaré", "Cambiar la cita", "Cancelar la cita");
        assertThat(message.buttons()).extracting(OutgoingMessage.Button::id)
                .containsExactly("v1|asiste|" + id, "v1|camb|" + id, "v1|canc|" + id);
        assertThat(telemetry.of(Reminder.class)).singleElement().extracting(Reminder::via).isEqualTo(ReminderVia.LIBRE);
    }

    @Test
    void conLaVentanaCerradaPorUnMinutoVaConPlantilla() {
        book(TUESDAY_10);
        allow();
        activity.touch(AgendaFixtures.CENTRO, LUCIA.pseudonym(), MONDAY_18.minus(Duration.ofHours(23).plusMinutes(51)));
        clock.set(MONDAY_18);

        service().tick();

        assertThat(sent).singleElement().isInstanceOf(TemplateMessage.class);
    }

    @Test
    void dosTicksSoloMandanUno() {
        book(TUESDAY_10);
        allow();
        clock.set(MONDAY_18);
        ReminderService service = service();

        service.tick();
        clock.advance(Duration.ofMinutes(10));
        assertThat(service.tick()).isEqualTo(new ReminderService.Result(0, 0));

        assertThat(sent).hasSize(1);
    }

    @Test
    void soloEntreLas18YLas21DelDiaAntes() {
        book(TUESDAY_10);
        allow();

        clock.set(MONDAY_18.minusSeconds(60));
        assertThat(service().tick().sent()).as("a las 17:59 todavía no").isZero();
        clock.set(MONDAY_18.plus(Duration.ofHours(3)));
        assertThat(service().tick().sent()).as("a las 21:00 ya no: de noche nunca").isZero();
        clock.set(MONDAY_18.plus(Duration.ofHours(3)).minusSeconds(60));
        assertThat(service().tick().sent()).as("a las 20:59 sí, si a las 18:00 no se pudo").isEqualTo(1);
    }

    @Test
    void unaCitaPedidaConPocaAntelacionNoSeRecuerda() {
        // Pedida a las 16:00, dos horas antes del recordatorio de las 18:00: se la acaba de dar ella misma.
        clock.set(MONDAY_18.minus(Duration.ofHours(2)));
        book(TUESDAY_10);
        // Y una de madrugada pedida con menos de 12 h, aunque sea más de 3 h antes del recordatorio.
        clock.set(Instant.parse("2026-10-26T13:30:00Z"));
        book(Instant.parse("2026-10-27T01:00:00Z"));
        allow();
        clock.set(MONDAY_18);

        assertThat(service().tick().sent()).isZero();
    }

    @Test
    void unaCitaCanceladaNoSeRecuerda() {
        String id = book(TUESDAY_10);
        allow();
        agenda.cancel(UUID.randomUUID().toString(), AgendaFixtures.CENTRO, id, LUCIA);
        clock.set(MONDAY_18);

        assertThat(service().tick().sent()).isZero();
    }

    @Test
    void unaCitaMovidaSeRecuerdaElDiaAntesDeLaFechaNueva() {
        String id = book(TUESDAY_10);
        allow();
        clock.set(MONDAY_18);
        assertThat(service().tick().sent()).isEqualTo(1);

        Instant wednesday = TUESDAY_10.plus(Duration.ofDays(1));
        agenda.reschedule(UUID.randomUUID().toString(), AgendaFixtures.CENTRO, id, new Interval(wednesday, wednesday.plusSeconds(1800)), LUCIA);
        clock.advance(Duration.ofMinutes(30));
        assertThat(service().tick().sent()).as("el martes a las 18:00 toca la nueva, no antes").isZero();

        clock.set(MONDAY_18.plus(Duration.ofDays(1)));
        assertThat(service().tick().sent()).isEqualTo(1);
        assertThat(sent).hasSize(2);
        assertThat(((TemplateMessage) sent.getLast()).bodyParams()).containsExactly("Corte caballero", "miércoles 28 de octubre", "10:00");
    }

    @Test
    void siElEnvioFallaSeApuntaYNoSeRepite() {
        book(TUESDAY_10);
        allow();
        clock.set(MONDAY_18);
        failure = new WhatsAppSendException(WhatsAppSendException.Kind.ERROR_CLIENTE, 131047, null);

        assertThat(service().tick()).isEqualTo(new ReminderService.Result(0, 1));
        assertThat(telemetry.of(Reminder.class)).singleElement()
                .isEqualTo(new Reminder(AgendaFixtures.CENTRO, LUCIA.pseudonym(), ReminderVia.PLANTILLA, ReminderResult.ERROR, 131047, 960));

        failure = null;
        clock.advance(Duration.ofMinutes(10));
        assertThat(service().tick()).as("antes uno perdido que uno repetido").isEqualTo(new ReminderService.Result(0, 0));
    }

    /**
     * La marca se pone antes de leer la actividad: si esa lectura falla, el recordatorio sale igual, con la plantilla
     * (que vale con la ventana abierta o cerrada), y la otra cita del lote se manda también.
     */
    @Test
    void siFallaLaLecturaDeLaActividadSaleConLaPlantillaYElRestoDelLoteSigue() {
        book(TUESDAY_10, LUCIA);
        book(TUESDAY_10.plus(Duration.ofHours(1)), MARTA);
        allow(LUCIA);
        allow(MARTA);
        unreadableActivity.add(LUCIA.pseudonym());
        activity.touch(AgendaFixtures.CENTRO, MARTA.pseudonym(), MONDAY_18.minus(Duration.ofHours(1)));
        clock.set(MONDAY_18);

        assertThat(service().tick()).isEqualTo(new ReminderService.Result(2, 0));

        assertThat(recipients).containsExactly(LUCIA.phone(), MARTA.phone());
        assertThat(sent.get(0)).as("la que no se pudo leer, con la plantilla").isInstanceOf(TemplateMessage.class);
        assertThat(sent.get(1)).as("la que tiene la ventana abierta, libre").isInstanceOf(Buttons.class);
        assertThat(telemetry.of(Reminder.class)).extracting(Reminder::via, Reminder::result).containsExactly(
                tuple(ReminderVia.PLANTILLA, ReminderResult.ENVIADO),
                tuple(ReminderVia.LIBRE, ReminderResult.ENVIADO));
    }

    /** Una cita que falla antes de la marca no aborta el lote ni se pierde: sale en el siguiente tick. */
    @Test
    void siUnaCitaFallaAntesDeLaMarcaLasDemasSalenYElSiguienteTickLaRecupera() {
        book(TUESDAY_10, LUCIA);
        book(TUESDAY_10.plus(Duration.ofHours(1)), MARTA);
        allow(LUCIA);
        allow(MARTA);
        unreadableConsent.add(LUCIA.pseudonym());
        clock.set(MONDAY_18);
        ReminderService service = service();

        assertThat(service.tick()).as("una enviada y una sin procesar").isEqualTo(new ReminderService.Result(1, 1));
        assertThat(recipients).containsExactly(MARTA.phone());

        unreadableConsent.clear();
        clock.advance(Duration.ofMinutes(10));
        assertThat(service.tick()).isEqualTo(new ReminderService.Result(1, 0));
        assertThat(recipients).containsExactly(MARTA.phone(), LUCIA.phone());
        clock.advance(Duration.ofMinutes(10));
        assertThat(service.tick()).as("y ninguna se repite").isEqualTo(new ReminderService.Result(0, 0));
    }

    @Test
    void conBajaOSinRecordatoriosEnLaFichaNoSaleNada() {
        book(TUESDAY_10);
        consents.record(AgendaFixtures.CENTRO, LUCIA.pseudonym(), new ReminderConsent(false, "v1", clock.instant()));
        clock.set(MONDAY_18);
        assertThat(service().tick().sent()).isZero();

        allow();
        business = AgendaFixtures.business(AgendaFixtures.barberiaCentro());
        assertThat(service().tick().sent()).isZero();
    }

    private String book(Instant start) {
        return book(start, LUCIA);
    }

    private String book(Instant start, AgendaCustomer customer) {
        BookResult result = agenda.book(UUID.randomUUID().toString().replace("-", "").substring(0, 22), AgendaFixtures.CENTRO,
                "p01", "s01", new Interval(start, start.plusSeconds(1800)), customer);
        return ((BookResult.Booked) result).appointment().id();
    }

    private void allow() {
        allow(LUCIA);
    }

    private void allow(AgendaCustomer customer) {
        consents.record(AgendaFixtures.CENTRO, customer.pseudonym(), new ReminderConsent(true, "v1", clock.instant()));
    }

    private ReminderService service() {
        return new ReminderService(agenda, new ConfiguredBusinessRepository(List.of(business)), consents, activity, usage,
                sender, telemetry, clock, MADRID, Duration.ofHours(23).plusMinutes(50));
    }

    @SuppressWarnings("unused")
    private static Appointment unused() {
        return null;
    }
}
