package com.pablocoviza.assistant.application.service.panel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.pablocoviza.assistant.application.port.out.AgendaPort;
import com.pablocoviza.assistant.application.port.out.BusinessMailer;
import com.pablocoviza.assistant.application.port.out.WhatsAppSendException;
import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.application.service.BusinessControls;
import com.pablocoviza.assistant.application.service.Pseudonymizer;
import com.pablocoviza.assistant.application.service.booking.BookingService;
import com.pablocoviza.assistant.application.service.panel.PanelService.Agenda;
import com.pablocoviza.assistant.application.service.panel.PanelService.Exchange;
import com.pablocoviza.assistant.application.service.panel.PanelService.PanelException;
import com.pablocoviza.assistant.application.service.panel.PanelService.Problem;
import com.pablocoviza.assistant.application.service.panel.PanelService.QuestionView;
import com.pablocoviza.assistant.application.service.panel.PanelService.Summary;
import com.pablocoviza.assistant.application.settings.ConversationSettings;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Panel;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.PanelAction;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.PanelResult;
import com.pablocoviza.assistant.domain.agenda.AgendaBlock;
import com.pablocoviza.assistant.domain.agenda.AgendaCustomer;
import com.pablocoviza.assistant.domain.agenda.Interval;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.ConversationTurn;
import com.pablocoviza.assistant.domain.model.ExcludedContact;
import com.pablocoviza.assistant.domain.model.LearnedAnswer;
import com.pablocoviza.assistant.domain.model.OutgoingMessage;
import com.pablocoviza.assistant.domain.model.PendingQuestion;
import com.pablocoviza.assistant.driven.memory.ConfiguredBusinessRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryAgenda;
import com.pablocoviza.assistant.driven.memory.InMemoryConsentRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryContactActivityRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryContactPauseRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryConversationRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryProposalRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryUsageRepository;
import com.pablocoviza.assistant.support.AgendaFixtures;
import com.pablocoviza.assistant.support.FakeTelemetry;
import com.pablocoviza.assistant.support.MutableClock;
import com.pablocoviza.assistant.support.TestControls;
import com.pablocoviza.assistant.support.TestPrivacyKeys;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * El panel de punta a punta con todo en memoria y un reloj fijo: lunes 26/10/2026 a las 9:00 de Madrid
 * (docs/panel-negocio.md, 9). CENTRO tiene agenda y correo; «otro» es el negocio del que una sesión de CENTRO no ve nada.
 */
class PanelServiceTest {

    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    private static final LocalDate TUESDAY = LocalDate.of(2026, 10, 27);
    private static final Business CENTRO = new Business(AgendaFixtures.CENTRO, "Barbería Centro", AgendaFixtures.PHONE_NUMBER_ID,
            "Eres el asistente de Barbería Centro.", "Ahora mismo no te puedo contestar bien.", "negocio@example.com", null,
            AgendaFixtures.barberiaCentro());
    private static final Business OTRO = new Business(new BusinessId("otro"), "Otro", "999", "instrucciones", "fallback",
            "otro@example.com");
    private static final ContactId PHONE = new ContactId("34600000001");
    private static final Pattern LINK = Pattern.compile("https://panel\\.example\\.com/panel#(p1\\.[A-Za-z0-9._-]+)");

    private final MutableClock clock = new MutableClock(Instant.parse("2026-10-26T08:00:00Z"), MADRID);
    private final FakeTelemetry telemetry = new FakeTelemetry();
    private final InMemoryUsageRepository usage = new InMemoryUsageRepository();
    private final InMemoryAgenda agenda = new InMemoryAgenda(clock);
    private final BusinessControls controls = TestControls.inMemory(clock);
    private final InMemoryContactPauseRepository contactPauses = new InMemoryContactPauseRepository();
    private final InMemoryContactActivityRepository activity = new InMemoryContactActivityRepository();
    private final InMemoryConversationRepository conversations = new InMemoryConversationRepository(clock);
    private final Pseudonymizer pseudonymizer = TestPrivacyKeys.pseudonymizer(CENTRO.id(), OTRO.id());
    private final ContactPseudonym lucia = pseudonymizer.pseudonymOf(CENTRO.id(), PHONE);
    private static final String IP = "198.51.100.7";
    private final List<String> mails = new ArrayList<>();
    private final List<String> sent = new ArrayList<>();
    /** Lo que el panel manda al segundo plano se hace aquí mismo, salvo en el test que lo mira. */
    private java.util.concurrent.Executor executor = Runnable::run;
    private BusinessMailer mailer = (business, to, subject, text) -> mails.add(to + "|" + subject + "|" + text);
    private WhatsAppSender sender = (business, to, text) -> {
        sent.add(to.phoneNumber() + "|" + text);
        return Optional.of("wamid.salida." + sent.size());
    };

    // ------------------------------------------------------------------------------------------ acceso

    @Test
    void elEnlaceVaAlCorreoDelNegocioUnaVezCadaVeinteMinutos() {
        PanelService panel = panel();

        panel.requestLink("nadie@example.com", "https://panel.example.com/panel", IP);
        assertThat(mails).isEmpty();
        assertThat(events()).containsExactly(tuple(null, PanelAction.ENLACE_PEDIDO, PanelResult.RECHAZADO));

        panel.requestLink("  Negocio@Example.com ", "https://panel.example.com/panel", IP);
        assertThat(mails).singleElement().asString().startsWith("negocio@example.com|Tu enlace al panel de Barbería Centro|")
                .contains("15 minutos", "https://panel.example.com/panel#p1.barberia-centro.");
        assertThat(events()).containsExactly(tuple(null, PanelAction.ENLACE_PEDIDO, PanelResult.RECHAZADO),
                tuple(CENTRO.id(), PanelAction.ENLACE_PEDIDO, PanelResult.OK), tuple(CENTRO.id(), PanelAction.ENLACE_ENVIADO, PanelResult.OK));

        // Otro antes de 20 minutos se ignora sin decirlo; pasados, vuelve a salir.
        clock.advance(Duration.ofMinutes(5));
        panel.requestLink("negocio@example.com", "https://panel.example.com/panel", IP);
        assertThat(mails).hasSize(1);
        assertThat(events()).last().isEqualTo(tuple(CENTRO.id(), PanelAction.ENLACE_PEDIDO, PanelResult.LIMITE));
        clock.advance(Duration.ofMinutes(20));
        panel.requestLink("negocio@example.com", "https://panel.example.com/panel", IP);
        assertThat(mails).hasSize(2);
    }

    /**
     * El correo del enlace (20/11/2026: el de antes cayó en spam): dice de qué negocio es y que lo ha pedido él, el
     * enlace va solo en su línea, con la dirección que le pasan y el token detrás de «#», y sin «¡» ni «pulsa aquí».
     */
    @Test
    void elCorreoDelEnlaceDiceQuienLoPidioYLlevaElEnlaceSoloEnSuLinea() {
        panel().requestLink("negocio@example.com", "https://pablocoviza.example/panel", IP);

        String[] mail = mails.getFirst().split("\\|", 3);
        assertThat(mail[1]).isEqualTo("Tu enlace al panel de Barbería Centro");
        List<String> lines = mail[2].lines().toList();
        assertThat(lines).hasSize(6).element(3).asString().matches("https://pablocoviza\\.example/panel#p1\\.barberia-centro\\.[A-Za-z0-9._-]+");
        assertThat(mail[2].replace(lines.get(3), "ENLACE")).isEqualTo("""
                Has pedido entrar en el panel de Barbería Centro hace un momento.

                Este es tu enlace:
                ENLACE

                Vale 15 minutos y una sola vez. Si no lo has pedido tú, no hagas nada: sin este correo nadie entra.""");
        assertThat(mail[2]).doesNotContain("¡").doesNotContainIgnoringCase("pulsa").doesNotContainIgnoringCase("haz clic");
    }

    /** Todo va en segundo plano: la llamada vuelve antes de buscar el correo, y lo que pase queda en los eventos. */
    @Test
    void laPeticionVuelveAlMomentoYElCorreoSaleEnSegundoPlano() {
        List<Runnable> pending = new ArrayList<>();
        executor = pending::add;
        PanelService panel = panel();

        panel.requestLink("negocio@example.com", "https://panel.example.com/panel", IP);
        assertThat(mails).isEmpty();
        assertThat(events()).isEmpty();
        assertThat(pending).hasSize(1);

        pending.getFirst().run();
        assertThat(mails).hasSize(1);
        assertThat(events()).last().isEqualTo(tuple(CENTRO.id(), PanelAction.ENLACE_ENVIADO, PanelResult.OK));
    }

    @Test
    void siElCorreoFallaQuedaEnElEventoYNoSeTumbaNada() {
        mailer = (business, to, subject, text) -> {
            throw new IllegalStateException("Scaleway caído");
        };

        panel().requestLink("negocio@example.com", "https://panel.example.com/panel", IP);
        assertThat(events()).last().isEqualTo(tuple(CENTRO.id(), PanelAction.ENLACE_ENVIADO, PanelResult.ERROR));
    }

    @Test
    void siFallaAlgoPorDebajoQuedaEnElEventoYNoSeTumbaNada() {
        mailer = (business, to, subject, text) -> {
            throw new IllegalStateException("Scaleway caído");
        };
        PanelService panel = new PanelService(new ConfiguredBusinessRepository(List.of(CENTRO, OTRO)), new PanelLinks(TestPrivacyKeys.key(7)),
                new InMemoryUsageRepository() {
                    @Override
                    public int increment(String key) {
                        throw new IllegalStateException("Firestore caído");
                    }
                }, mailer, agenda, controls, contactPauses, activity, sender, pseudonymizer, conversations,
                new ConversationSettings(Duration.ofHours(24), 8, 600), telemetry, clock, MADRID, executor);

        panel.requestLink("negocio@example.com", "https://panel.example.com/panel", IP);
        assertThat(mails).isEmpty();
        assertThat(events()).containsExactly(tuple(null, PanelAction.ENLACE_PEDIDO, PanelResult.ERROR));
    }

    /** Quien conozca el correo del negocio no le llena el buzón: cinco enlaces al día, aunque pasen los 20 minutos. */
    @Test
    void comoMuchoCincoEnlacesPorNegocioYDia() {
        PanelService panel = panel();

        for (int i = 0; i < PanelService.MAX_LINKS_PER_BUSINESS_PER_DAY; i++) {
            panel.requestLink("negocio@example.com", "https://panel.example.com/panel", IP);
            clock.advance(Duration.ofMinutes(21));
        }
        assertThat(mails).hasSize(5);

        panel.requestLink("negocio@example.com", "https://panel.example.com/panel", "203.0.113.9");
        assertThat(mails).hasSize(5);
        assertThat(events()).last().isEqualTo(tuple(CENTRO.id(), PanelAction.ENLACE_PEDIDO, PanelResult.LIMITE));

        // Al día siguiente, otra vez.
        clock.advance(Duration.ofHours(24));
        panel.requestLink("negocio@example.com", "https://panel.example.com/panel", IP);
        assertThat(mails).hasSize(6);
    }

    /** Una IP que prueba correos: a partir de diez peticiones al día no se mira ni el correo. */
    @Test
    void comoMuchoDiezPeticionesPorIpYDiaConCualquierCorreo() {
        PanelService panel = panel();

        for (int i = 0; i < PanelService.MAX_LINK_REQUESTS_PER_IP_PER_DAY; i++) {
            panel.requestLink("prueba" + i + "@example.com", "https://panel.example.com/panel", IP);
        }
        assertThat(events()).hasSize(10).allSatisfy(event -> assertThat(event).isEqualTo(tuple(null, PanelAction.ENLACE_PEDIDO, PanelResult.RECHAZADO)));

        panel.requestLink("negocio@example.com", "https://panel.example.com/panel", IP);
        assertThat(mails).as("la undécima de la misma IP, aunque sea el correo bueno, no manda nada").isEmpty();
        assertThat(events()).last().isEqualTo(tuple(null, PanelAction.ENLACE_PEDIDO, PanelResult.LIMITE));

        // Desde otra IP, el negocio recibe su enlace; y una IPv6 se cuenta por su /64, como en el chat de la web.
        panel.requestLink("negocio@example.com", "https://panel.example.com/panel", "2001:db8:1:2::/64");
        assertThat(mails).hasSize(1);
    }

    @Test
    void elEnlaceSeCanjeaUnaSolaVezYAntesDeQuinceMinutos() {
        PanelService panel = panel();
        String link = link(panel);

        Exchange exchange = panel.exchange(link);

        assertThat(exchange.result()).isEqualTo(PanelResult.OK);
        assertThat(exchange.session()).startsWith("s1.barberia-centro.");
        assertThat(exchange.expiresAt()).isEqualTo(clock.instant().plus(Duration.ofHours(8)));
        assertThat(panel.authenticate(exchange.session())).get().extracting(s -> s.business().id()).isEqualTo(CENTRO.id());
        assertThat(panel.authenticate(link)).as("un enlace no es una sesión").isEmpty();
        assertThat(panel.exchange(link).result()).as("segunda vez").isEqualTo(PanelResult.USADO);
        assertThat(panel.exchange("p1.barberia-centro.1.AAAAAAAAAAA.x").result()).isEqualTo(PanelResult.RECHAZADO);
        assertThat(panel.exchange(null).result()).isEqualTo(PanelResult.RECHAZADO);
        assertThat(events()).containsExactly(tuple(CENTRO.id(), PanelAction.SESION, PanelResult.OK),
                tuple(CENTRO.id(), PanelAction.SESION, PanelResult.USADO), tuple(null, PanelAction.SESION, PanelResult.RECHAZADO),
                tuple(null, PanelAction.SESION, PanelResult.RECHAZADO));

        clock.advance(Duration.ofMinutes(20));
        String later = link(panel);
        clock.advance(Duration.ofMinutes(15));
        assertThat(panel.exchange(later).result()).isEqualTo(PanelResult.CADUCADO);
        assertThat(events()).containsExactly(tuple(CENTRO.id(), PanelAction.SESION, PanelResult.CADUCADO));

        clock.advance(Duration.ofHours(8));
        assertThat(panel.authenticate(exchange.session())).as("la sesión dura 8 horas").isEmpty();
    }

    @Test
    void unEnlaceDeUnNegocioQueYaNoExisteNoVale() {
        PanelService panel = panel();
        String link = new PanelLinks(TestPrivacyKeys.key(7)).link(new BusinessId("nadie"), clock.instant().plusSeconds(600));

        assertThat(panel.exchange(link).result()).isEqualTo(PanelResult.RECHAZADO);
        assertThat(panel.authenticate(new PanelLinks(TestPrivacyKeys.key(7)).session(new BusinessId("nadie"),
                clock.instant().plusSeconds(600)))).isEmpty();
    }

    // ------------------------------------------------------------------------------------------ resumen y citas

    @Test
    void elResumenDiceElNegocioSusProfesionalesYSiEstaCallado() {
        PanelService panel = panel();

        Summary summary = panel.summary(CENTRO);

        assertThat(summary.name()).isEqualTo("Barbería Centro");
        assertThat(summary.agenda()).isTrue();
        assertThat(summary.professionals()).extracting(p -> p.id()).containsExactly("p01");
        assertThat(summary.pausedUntil()).isNull();
        assertThat(summary.today()).isEqualTo(LocalDate.of(2026, 10, 26));
        assertThat(panel.summary(OTRO).agenda()).isFalse();
        assertThat(panel.summary(OTRO).professionals()).isEmpty();
    }

    @Test
    void lasCitasYLosBloqueosDelTramoEnLaHoraDelNegocio() {
        PanelService panel = panel();
        agenda.book("cita-lucia", CENTRO.id(), "p01", "s01", slot(TUESDAY, 10, 0, 30), new AgendaCustomer(lucia, PHONE));
        agenda.book("cita-otro", OTRO.id(), "p01", "s01", slot(TUESDAY, 11, 0, 30), new AgendaCustomer(lucia, PHONE));
        AgendaBlock block = panel.block(CENTRO, "p01", LocalDateTime.of(2026, 10, 28, 16, 0), LocalDateTime.of(2026, 10, 28, 18, 0),
                AgendaBlock.Reason.HUECO);

        Agenda week = panel.agenda(CENTRO, LocalDate.of(2026, 10, 26), LocalDate.of(2026, 11, 1));

        assertThat(week.appointments()).singleElement().satisfies(listed -> {
            assertThat(listed.appointment().id()).isEqualTo("cita-lucia");
            assertThat(listed.hint()).isEqualTo("001");
        });
        assertThat(week.blocks()).containsExactly(block);
        assertThat(panel.agenda(CENTRO, TUESDAY, TUESDAY).blocks()).isEmpty();
        assertThat(panel.agenda(CENTRO, LocalDate.of(2026, 10, 28), LocalDate.of(2026, 10, 28)).appointments()).isEmpty();
        assertThat(panel.agenda(OTRO, TUESDAY, TUESDAY)).as("sin agenda, nada").isEqualTo(new Agenda(List.of(), List.of()));
        assertThatThrownBy(() -> panel.agenda(CENTRO, TUESDAY, TUESDAY.minusDays(1))).isInstanceOf(PanelException.class)
                .extracting(e -> ((PanelException) e).problem()).isEqualTo(Problem.FECHAS);
        assertThatThrownBy(() -> panel.agenda(CENTRO, TUESDAY, TUESDAY.plusDays(14))).as("15 días")
                .extracting(e -> ((PanelException) e).problem()).isEqualTo(Problem.FECHAS);
        assertThat(panel.agenda(CENTRO, TUESDAY, TUESDAY.plusDays(13)).blocks()).as("14 días").containsExactly(block);
    }

    // ------------------------------------------------------------------------------------------ bloqueos

    @Test
    void unBloqueoQuitaElHuecoDeLaCitaYSePuedeQuitar() {
        PanelService panel = panel();
        BookingService booking = booking();
        AgendaCustomer customer = new AgendaCustomer(lucia, PHONE);
        OutgoingMessage.Buttons before = (OutgoingMessage.Buttons) booking.onText(CENTRO, customer,
                "Hola, ¿tenéis hueco el martes para cortarme el pelo?", clock.instant(), "v1:ref1").orElseThrow().message();
        assertThat(before.buttons()).extracting(OutgoingMessage.Button::title).containsExactly("10:00", "10:15", "Otras horas");

        AgendaBlock block = panel.block(CENTRO, "p01", LocalDateTime.of(2026, 10, 27, 10, 0), LocalDateTime.of(2026, 10, 27, 10, 30),
                AgendaBlock.Reason.HUECO);

        assertThat(block.interval()).isEqualTo(slot(TUESDAY, 10, 0, 30));
        OutgoingMessage.Buttons after = (OutgoingMessage.Buttons) booking.onText(CENTRO, customer,
                "Hola, ¿tenéis hueco el martes para cortarme el pelo?", clock.instant(), "v1:ref2").orElseThrow().message();
        assertThat(after.buttons()).extracting(OutgoingMessage.Button::title).containsExactly("10:30", "10:45", "Otras horas");
        assertThat(agenda.book("k", CENTRO.id(), "p01", "s01", slot(TUESDAY, 10, 0, 30), customer)).isInstanceOf(AgendaPort.BookResult.Taken.class);

        assertThat(panel.unblock(OTRO, block.id())).as("otro negocio no lo quita").isFalse();
        assertThat(panel.unblock(CENTRO, block.id())).isTrue();
        assertThat(panel.unblock(CENTRO, block.id())).isFalse();
        assertThat(panel.unblock(CENTRO, "../x")).isFalse();
        assertThat(agenda.book("k2", CENTRO.id(), "p01", "s01", slot(TUESDAY, 10, 0, 30), customer)).isInstanceOf(AgendaPort.BookResult.Booked.class);
        assertThat(events()).containsExactly(tuple(CENTRO.id(), PanelAction.BLOQUEO, PanelResult.OK),
                tuple(OTRO.id(), PanelAction.DESBLOQUEO, PanelResult.RECHAZADO), tuple(CENTRO.id(), PanelAction.DESBLOQUEO, PanelResult.OK),
                tuple(CENTRO.id(), PanelAction.DESBLOQUEO, PanelResult.RECHAZADO), tuple(CENTRO.id(), PanelAction.DESBLOQUEO, PanelResult.RECHAZADO));
    }

    /** La lista del panel: todos los pendientes por orden de inicio, sin depender de la pestaña de las citas. */
    @Test
    void losBloqueosPendientesSalenTodosPorOrden() {
        PanelService panel = panel();
        AgendaBlock later = panel.block(CENTRO, "p01", LocalDateTime.of(2026, 11, 20, 10, 0), LocalDateTime.of(2026, 11, 27, 20, 0),
                AgendaBlock.Reason.VACACIONES);
        AgendaBlock soon = panel.block(CENTRO, "p01", LocalDateTime.of(2026, 10, 28, 11, 0), LocalDateTime.of(2026, 10, 28, 12, 0),
                AgendaBlock.Reason.HUECO);

        assertThat(panel.blocks(CENTRO)).containsExactly(soon, later);
        assertThat(panel.blocks(OTRO)).as("sin agenda").isEmpty();
        panel.unblock(CENTRO, soon.id());
        assertThat(panel.blocks(CENTRO)).containsExactly(later);
    }

    @Test
    void unBloqueoQueNoCuadraSeRechazaConSuMotivo() {
        PanelService panel = panel();
        LocalDateTime from = LocalDateTime.of(2026, 10, 27, 10, 0);

        assertThat(problem(() -> panel.block(OTRO, "p01", from, from.plusHours(1), AgendaBlock.Reason.HUECO))).isEqualTo(Problem.SIN_AGENDA);
        assertThat(problem(() -> panel.block(CENTRO, "p09", from, from.plusHours(1), AgendaBlock.Reason.HUECO))).isEqualTo(Problem.PROFESIONAL);
        assertThat(problem(() -> panel.block(CENTRO, null, from, from.plusHours(1), AgendaBlock.Reason.HUECO))).isEqualTo(Problem.PROFESIONAL);
        assertThat(problem(() -> panel.block(CENTRO, "p01", from, from.plusMinutes(4), AgendaBlock.Reason.HUECO))).isEqualTo(Problem.TRAMO);
        assertThat(problem(() -> panel.block(CENTRO, "p01", from, from, AgendaBlock.Reason.HUECO))).isEqualTo(Problem.TRAMO);
        assertThat(problem(() -> panel.block(CENTRO, "p01", from.plusHours(1), from, AgendaBlock.Reason.HUECO))).isEqualTo(Problem.TRAMO);
        assertThat(problem(() -> panel.block(CENTRO, "p01", from, from.plusDays(32), AgendaBlock.Reason.VACACIONES))).isEqualTo(Problem.TRAMO);
        assertThat(problem(() -> panel.block(CENTRO, "p01", from.minusDays(3), from.minusDays(2), AgendaBlock.Reason.HUECO))).as("ya pasó")
                .isEqualTo(Problem.TRAMO);
        assertThat(problem(() -> panel.block(CENTRO, "p01", null, from, AgendaBlock.Reason.HUECO))).isEqualTo(Problem.TRAMO);
        assertThat(problem(() -> panel.block(CENTRO, "p01", from, from.plusHours(1), null))).isEqualTo(Problem.TRAMO);
        assertThat(events()).isEmpty();

        for (int i = 0; i < PanelService.MAX_BLOCKS; i++) {
            panel.block(CENTRO, "p01", from.plusDays(i % 20), from.plusDays(i % 20).plusMinutes(30), AgendaBlock.Reason.HUECO);
        }
        assertThat(problem(() -> panel.block(CENTRO, "p01", from, from.plusHours(1), AgendaBlock.Reason.HUECO))).isEqualTo(Problem.LIMITE);
        assertThat(events()).last().isEqualTo(tuple(CENTRO.id(), PanelAction.BLOQUEO, PanelResult.LIMITE));
    }

    // ------------------------------------------------------------------------------------------ el asistente

    @Test
    void callarYReactivarAlAsistente() {
        PanelService panel = panel();

        Instant until = panel.silence(CENTRO, LocalDateTime.of(2026, 10, 29, 9, 0));

        assertThat(until).isEqualTo(LocalDateTime.of(2026, 10, 29, 9, 0).atZone(MADRID).toInstant());
        assertThat(controls.pauses().pausedUntil(CENTRO.id())).contains(until);
        assertThat(panel.summary(CENTRO).pausedUntil()).isEqualTo(until);
        assertThat(panel.summary(OTRO).pausedUntil()).isNull();

        panel.resume(CENTRO);
        assertThat(controls.pauses().pausedUntil(CENTRO.id())).isEmpty();
        assertThat(problem(() -> panel.silence(CENTRO, LocalDateTime.of(2026, 10, 26, 8, 0)))).as("ya pasó").isEqualTo(Problem.TRAMO);
        assertThat(problem(() -> panel.silence(CENTRO, LocalDateTime.of(2026, 11, 27, 9, 0)))).as("más de 31 días").isEqualTo(Problem.TRAMO);
        assertThat(problem(() -> panel.silence(CENTRO, null))).isEqualTo(Problem.TRAMO);
        assertThat(events()).containsExactly(tuple(CENTRO.id(), PanelAction.CALLAR, PanelResult.OK), tuple(CENTRO.id(), PanelAction.REACTIVAR, PanelResult.OK));
    }

    // ------------------------------------------------------------------------------------------ excluidos

    @Test
    void excluirGuardaElSeudonimoYLasCifrasYReadmitirLoQuita() {
        PanelService panel = panel();

        ExcludedContact excluded = panel.exclude(CENTRO, "+34 600 00 00 01");

        assertThat(excluded.contact()).isEqualTo(lucia);
        assertThat(excluded.hint()).isEqualTo("001");
        assertThat(excluded.since()).isEqualTo(clock.instant());
        assertThat(panel.exclude(CENTRO, "600000001").contact()).as("en España, nueve cifras valen").isEqualTo(lucia);
        assertThat(panel.excluded(CENTRO)).hasSize(1);
        assertThat(panel.excluded(OTRO)).isEmpty();
        assertThat(controls.excluded().isExcluded(CENTRO.id(), lucia)).isTrue();
        assertThat(controls.excluded().isExcluded(OTRO.id(), lucia)).isFalse();
        assertThat(problem(() -> panel.exclude(CENTRO, "abc"))).isEqualTo(Problem.TELEFONO);
        assertThat(problem(() -> panel.exclude(CENTRO, ""))).isEqualTo(Problem.TELEFONO);
        assertThat(problem(() -> panel.exclude(CENTRO, null))).isEqualTo(Problem.TELEFONO);

        assertThat(panel.readmit(OTRO, lucia.value())).as("otro negocio no lo readmite").isFalse();
        assertThat(panel.readmit(CENTRO, lucia.value())).isTrue();
        assertThat(panel.readmit(CENTRO, lucia.value())).isFalse();
        assertThat(problem(() -> panel.readmit(CENTRO, "no vale"))).isEqualTo(Problem.NO_EXISTE);
        assertThat(controls.excluded().isExcluded(CENTRO.id(), lucia)).isFalse();
        assertThat(events()).extracting(t -> t.toArray()[1], t -> t.toArray()[2]).containsExactly(
                tuple(PanelAction.EXCLUIR, PanelResult.OK), tuple(PanelAction.EXCLUIR, PanelResult.OK),
                tuple(PanelAction.READMITIR, PanelResult.RECHAZADO), tuple(PanelAction.READMITIR, PanelResult.OK),
                tuple(PanelAction.READMITIR, PanelResult.RECHAZADO));
    }

    @Test
    void comoMuchoCienExcluidos() {
        PanelService panel = panel();
        for (int i = 0; i < PanelService.MAX_EXCLUDED; i++) {
            panel.exclude(CENTRO, "346001" + String.format("%05d", i));
        }

        assertThat(problem(() -> panel.exclude(CENTRO, "34600199999"))).isEqualTo(Problem.LIMITE);
        assertThat(events()).last().isEqualTo(tuple(CENTRO.id(), PanelAction.EXCLUIR, PanelResult.LIMITE));
    }

    // ------------------------------------------------------------------------------------------ consultas

    @Test
    void laRespuestaAUnaConsultaSeMandaCierraReanudaYAprende() {
        PanelService panel = panel();
        PendingQuestion question = pending(clock.instant().minus(Duration.ofHours(2)));
        contactPauses.extendPause(CENTRO.id(), lucia, clock.instant().plus(Duration.ofHours(10)));

        List<QuestionView> views = panel.questions(CENTRO);

        assertThat(views).singleElement().satisfies(view -> {
            assertThat(view.id()).isEqualTo(question.id());
            assertThat(view.askedAt()).isEqualTo(question.askedAt());
            assertThat(view.hint()).isEqualTo("001");
            assertThat(view.question()).isEqualTo("¿Hacéis tatuajes?");
            assertThat(view.answerable()).isTrue();
        });
        assertThat(panel.questions(OTRO)).isEmpty();

        PanelService.Answered answered = panel.answer(CENTRO, question.id(), "  No, solo barbería. Si quieres, te paso un sitio.  ", true,
                "¿Hacéis tatuajes?");

        assertThat(answered.learned()).isTrue();
        assertThat(sent).containsExactly("34600000001|Barbería Centro te contesta:\n\nNo, solo barbería. Si quieres, te paso un sitio.");
        assertThat(controls.questions().pending(CENTRO.id())).isEmpty();
        assertThat(controls.questions().find(CENTRO.id(), question.id())).get().extracting(PendingQuestion::status)
                .isEqualTo(PendingQuestion.Status.CONTESTADA);
        assertThat(contactPauses.pausedUntil(CENTRO.id(), lucia)).as("el asistente vuelve a atenderle").isEmpty();
        assertThat(conversations.recent(CENTRO.id(), lucia, Instant.EPOCH)).extracting(ConversationTurn::speaker)
                .containsExactly(ConversationTurn.Speaker.CLIENTE, ConversationTurn.Speaker.ASISTENTE);
        assertThat(conversations.recent(CENTRO.id(), lucia, Instant.EPOCH).getLast().text()).startsWith("Barbería Centro te contesta:");
        assertThat(panel.learned(CENTRO)).singleElement().satisfies(learned -> {
            assertThat(learned.question()).isEqualTo("¿Hacéis tatuajes?");
            assertThat(learned.answer()).isEqualTo("No, solo barbería. Si quieres, te paso un sitio.");
        });
        assertThat(usage.businessUsage(CENTRO.id(), YearMonth.of(2026, 10)).replies()).as("cuenta como respuesta de servicio").isEqualTo(1);
        assertThat(events()).containsExactly(tuple(CENTRO.id(), PanelAction.RESPUESTA, PanelResult.OK), tuple(CENTRO.id(), PanelAction.APRENDIDA, PanelResult.OK));
        assertThat(problem(() -> panel.answer(CENTRO, question.id(), "otra vez", false, null))).isEqualTo(Problem.YA_CONTESTADA);
        assertThat(sent).hasSize(1);
    }

    @Test
    void sinVentanaNoSeMandaNadaYLaPreguntaSoloSaleSiSigueEnLaMemoria() {
        PanelService panel = panel();
        PendingQuestion question = pending(clock.instant().minus(Duration.ofHours(2)));
        clock.advance(Duration.ofHours(23));

        QuestionView view = panel.questions(CENTRO).getFirst();

        assertThat(view.answerable()).as("han pasado más de 23 h 50 min desde su último mensaje").isFalse();
        assertThat(view.question()).as("la memoria de 24 h ya no la tiene").isNull();
        assertThat(problem(() -> panel.answer(CENTRO, question.id(), "No.", false, null))).isEqualTo(Problem.VENTANA_CERRADA);
        assertThat(sent).isEmpty();
        assertThat(controls.questions().pending(CENTRO.id())).hasSize(1);
        assertThat(events()).last().isEqualTo(tuple(CENTRO.id(), PanelAction.RESPUESTA, PanelResult.VENTANA_CERRADA));
    }

    @Test
    void unaRespuestaQueNoCuadraNoSeManda() {
        PanelService panel = panel();
        PendingQuestion question = pending(clock.instant());

        assertThat(problem(() -> panel.answer(CENTRO, question.id(), "  ", false, null))).isEqualTo(Problem.TEXTO);
        assertThat(problem(() -> panel.answer(CENTRO, question.id(), "x".repeat(601), false, null))).isEqualTo(Problem.TEXTO);
        assertThat(problem(() -> panel.answer(CENTRO, question.id(), "No.", true, " "))).as("aprender sin pregunta").isEqualTo(Problem.TEXTO);
        assertThat(problem(() -> panel.answer(CENTRO, question.id(), "x".repeat(301), true, "¿Tatuajes?"))).as("aprendida larga").isEqualTo(Problem.TEXTO);
        assertThat(problem(() -> panel.answer(OTRO, question.id(), "No.", false, null))).as("otro negocio").isEqualTo(Problem.NO_EXISTE);
        assertThat(problem(() -> panel.answer(CENTRO, "no-existe-xx", "No.", false, null))).isEqualTo(Problem.NO_EXISTE);
        assertThat(problem(() -> panel.answer(CENTRO, "../x", "No.", false, null))).isEqualTo(Problem.NO_EXISTE);
        assertThat(sent).isEmpty();
        assertThat(panel.learned(CENTRO)).isEmpty();
        assertThat(controls.questions().pending(CENTRO.id())).hasSize(1);
    }

    @Test
    void siMetaFallaLaConsultaSigueAbiertaYSeApunta() {
        sender = (business, to, text) -> {
            throw new WhatsAppSendException(WhatsAppSendException.Kind.ERROR_SERVIDOR, null, null);
        };
        PanelService panel = panel();
        PendingQuestion question = pending(clock.instant());

        assertThatThrownBy(() -> panel.answer(CENTRO, question.id(), "No.", true, "¿Tatuajes?")).isInstanceOf(WhatsAppSendException.class);

        assertThat(controls.questions().pending(CENTRO.id())).hasSize(1);
        assertThat(panel.learned(CENTRO)).as("sin enviar, no se aprende").isEmpty();
        assertThat(events()).containsExactly(tuple(CENTRO.id(), PanelAction.RESPUESTA, PanelResult.ERROR));
    }

    // ------------------------------------------------------------------------------------------ aprendidas

    @Test
    void lasAprendidasSeAnadenSeListanYSeOlvidanHastaTreinta() {
        PanelService panel = panel();

        LearnedAnswer learned = panel.learn(CENTRO, " ¿Tenéis parking? ", "Hay uno público a 50 m.");

        assertThat(learned.question()).isEqualTo("¿Tenéis parking?");
        assertThat(panel.learned(CENTRO)).containsExactly(learned);
        assertThat(panel.learned(OTRO)).isEmpty();
        assertThat(problem(() -> panel.learn(CENTRO, "", "x"))).isEqualTo(Problem.TEXTO);
        assertThat(problem(() -> panel.learn(CENTRO, "x", null))).isEqualTo(Problem.TEXTO);
        assertThat(panel.forget(OTRO, learned.id())).isFalse();
        assertThat(panel.forget(CENTRO, learned.id())).isTrue();
        assertThat(panel.forget(CENTRO, learned.id())).isFalse();
        assertThat(panel.learned(CENTRO)).isEmpty();

        for (int i = 0; i < PanelService.MAX_LEARNED; i++) {
            panel.learn(CENTRO, "Pregunta " + i, "Respuesta " + i);
        }
        assertThat(problem(() -> panel.learn(CENTRO, "Una más", "No cabe"))).isEqualTo(Problem.LIMITE);
        assertThat(events()).extracting(t -> t.toArray()[1], t -> t.toArray()[2]).startsWith(
                tuple(PanelAction.APRENDIDA, PanelResult.OK), tuple(PanelAction.OLVIDADA, PanelResult.RECHAZADO),
                tuple(PanelAction.OLVIDADA, PanelResult.OK), tuple(PanelAction.OLVIDADA, PanelResult.RECHAZADO));
        assertThat(events()).last().isEqualTo(tuple(CENTRO.id(), PanelAction.APRENDIDA, PanelResult.LIMITE));
    }

    // ------------------------------------------------------------------------------------------ ayudas

    private PanelService panel() {
        return new PanelService(new ConfiguredBusinessRepository(List.of(CENTRO, OTRO)), new PanelLinks(TestPrivacyKeys.key(7)), usage,
                mailer, agenda, controls, contactPauses, activity, sender, pseudonymizer, conversations,
                new ConversationSettings(Duration.ofHours(24), 8, 600), telemetry, clock, MADRID, executor);
    }

    private BookingService booking() {
        return new BookingService(agenda, new InMemoryProposalRepository(), usage, (b, notice) -> { }, new InMemoryConsentRepository(),
                telemetry, clock, MADRID);
    }

    /** Pide un enlace y lo saca del correo. */
    private String link(PanelService panel) {
        int before = mails.size();
        panel.requestLink("negocio@example.com", "https://panel.example.com/panel", IP);
        assertThat(mails).hasSize(before + 1);
        Matcher matcher = LINK.matcher(mails.getLast());
        assertThat(matcher.find()).isTrue();
        telemetry.clear();
        return matcher.group(1);
    }

    /** Una consulta de Lucía, con su pregunta en la memoria y su último mensaje a esa hora. */
    private PendingQuestion pending(Instant askedAt) {
        PendingQuestion question = new PendingQuestion("consulta-" + askedAt.getEpochSecond(), CENTRO.id(), lucia, "001", PHONE, askedAt,
                PendingQuestion.Status.PENDIENTE);
        controls.questions().create(question);
        activity.touch(CENTRO.id(), lucia, askedAt);
        conversations.append(CENTRO.id(), lucia, List.of(new ConversationTurn(ConversationTurn.Speaker.CLIENTE, "¿Hacéis tatuajes?", askedAt)),
                8, askedAt.minus(Duration.ofHours(24)), askedAt.plus(Duration.ofHours(24)));
        return question;
    }

    private static Interval slot(LocalDate day, int hour, int minute, int minutes) {
        Instant start = day.atTime(hour, minute).atZone(MADRID).toInstant();
        return new Interval(start, start.plusSeconds(minutes * 60L));
    }

    private static Problem problem(Runnable action) {
        try {
            action.run();
        } catch (PanelException e) {
            return e.problem();
        }
        throw new AssertionError("Se esperaba un rechazo");
    }

    private List<org.assertj.core.groups.Tuple> events() {
        return telemetry.of(Panel.class).stream().map(e -> tuple(e.business(), e.action(), e.result())).toList();
    }
}
