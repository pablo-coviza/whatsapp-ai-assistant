package com.pablocoviza.assistant.driving.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.pablocoviza.assistant.application.port.out.AgendaPort;
import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.application.service.Pseudonymizer;
import com.pablocoviza.assistant.domain.agenda.AgendaCustomer;
import com.pablocoviza.assistant.domain.agenda.BusyInterval;
import com.pablocoviza.assistant.domain.agenda.Interval;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.OutgoingMessage;
import com.pablocoviza.assistant.support.AgendaFixtures;
import com.pablocoviza.assistant.support.EventSchemas;
import com.pablocoviza.assistant.support.FakeAiProvider;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * La cita de punta a punta por el webhook firmado, con la ficha de Barbería Centro (perfil agenda) y el reloj de
 * verdad: siempre se elige lo primero que se ofrece, salvo en la frase con hora, que busca una hora libre. Las mismas pruebas con la agenda en memoria y en el
 * emulador de Firestore. Cada evento se valida contra su esquema y en el log no aparecen ni el teléfono ni el
 * texto del cliente.
 */
abstract class BookingWebhookScenarios {

    static final String APP_SECRET = "secreto-de-prueba";
    static final String JD_NUMBER = "1234567891";
    static final String NORA_NUMBER = "1234567890";
    private static final String TEXT = "Hola, soy Lucía y quiero cita para un corte de pelo";
    private static final String AI_NOTICE = "Hola, soy el asistente virtual con IA de Barbería Centro."
            + " Si prefieres que te conteste una persona, escribe PERSONA.";
    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");

    @Autowired
    private WhatsAppWebhookController controller;

    @Autowired
    private List<Sent> sent;

    @Autowired
    private FakeAiProvider claude;

    @Autowired
    protected AgendaPort agenda;

    @Autowired
    private Pseudonymizer pseudonymizer;

    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    private final StringBuilder wamids = new StringBuilder();
    protected final String phone = "3469" + (1_000_000 + new Random().nextInt(9_000_000));
    private MockMvc mvc;

    /** Lo enviado al cliente, con el texto ya armado. */
    record Sent(String phoneNumberId, ContactId to, OutgoingMessage message) {
    }

    @BeforeEach
    void setUp() {
        sent.clear();
        claude.replyingWith(null);
        appender.start();
        root.addAppender(appender);
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @AfterEach
    void tearDown() {
        root.detachAppender(appender);
    }

    @Test
    void reservaCambiaYCancelaSinPasarPorLaIa() throws Exception {
        int aiCalls = claude.calls();

        OutgoingMessage.Buttons suggestion = buttons(text(TEXT));
        // El texto empieza por «Hola, »: el aviso de IA, el saludo corto y la tarjeta.
        assertThat(suggestion.body()).isEqualTo(AI_NOTICE + "\n\n¡Hola!\n\n"
                + "Corte caballero (30 min, 15 €). Lo primero que tengo:");
        assertThat(suggestion.buttons().getLast().title()).isEqualTo("Otro día");
        OutgoingMessage.Buttons summary = buttons(buttonReply(suggestion.buttons().getFirst().id()));
        assertThat(summary.body()).doesNotStartWith("Hola, soy").doesNotStartWith("¡").endsWith("¿Te la reservo?");
        text(buttonReply(summary.buttons().getFirst().id()));
        Instant booked = agenda.upcoming(AgendaFixtures.CENTRO, customer(), Instant.now()).getFirst().interval().start();

        OutgoingMessage.ListMenu changeDays = list(text("¿Puedo cambiar la hora de mi cita?"));
        assertThat(changeDays.body()).startsWith("Vamos a cambiar tu cita del");
        // Otro día entero (el segundo de la lista): siempre tiene horas de sobra, y no es el de la cita.
        OutgoingMessage.ListMenu changeHours = list(listReply(changeDays.rows().get(1).id()));
        OutgoingMessage.Buttons changeSummary = buttons(listReply(changeHours.rows().get(1).id()));
        assertThat(changeSummary.body()).startsWith("Cambio tu cita:");
        text(buttonReply(changeSummary.buttons().getFirst().id()));
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, customer(), Instant.now())).singleElement()
                .satisfies(a -> assertThat(a.interval().start()).as("cambiada").isNotEqualTo(booked));

        OutgoingMessage.Buttons cancel = buttons(text("Quiero cancelar mi cita"));
        assertThat(cancel.body()).startsWith("¿Cancelo tu cita?");
        text(buttonReply(cancel.buttons().getFirst().id()));
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, customer(), Instant.now())).as("cancelada").isEmpty();
        assertThat(buttons(text("mis citas")).body()).isEqualTo("No tengo ninguna cita pendiente a nombre de este número.");

        assertThat(claude.calls()).as("la cita no gasta IA").isEqualTo(aiCalls);
        assertThat(sent).allSatisfy(s -> assertThat(s.phoneNumberId()).isEqualTo(JD_NUMBER));
        List<String> events = events();
        events.forEach(line -> assertThat(EventSchemas.errors(line)).as(line).isEmpty());
        assertThat(count(events, "\"evento\":\"atencion\"")).isEqualTo(count(events, "\"evento\":\"mensaje_recibido\""))
                .isEqualTo(count(events, "\"evento\":\"atencion\",\"schema_version\":3")).isEqualTo(10);
        assertThat(count(events, "\"evento\":\"cita\",\"schema_version\":2")).isGreaterThanOrEqualTo(10);
        assertThat(count(events, "\"paso\":\"hecha\"")).isEqualTo(3);
        assertThat(events).anyMatch(e -> e.contains("\"evento\":\"whatsapp_envio\",\"schema_version\":2") && e.contains("\"tipo\":\"lista\""))
                .anyMatch(e -> e.contains("\"evento\":\"whatsapp_envio\",\"schema_version\":2") && e.contains("\"tipo\":\"botones\""));
        assertNoPersonalDataInLogs();
    }

    /** «¿Tienes hueco el lunes a las 17:15 para un corte?» con esa hora libre: el resumen directo y un toque. */
    @Test
    void unaFraseConHoraLibreReservaConUnSoloToque() throws Exception {
        LocalDateTime free = freeMondaySlot(Duration.ofMinutes(30));
        String time = "%d:%02d".formatted(free.getHour(), free.getMinute());

        OutgoingMessage.Buttons summary = buttons(text("¿Tienes hueco el lunes a las " + time + " para un corte?"));

        assertThat(summary.body()).contains("Corte caballero (30 min, 15 €)", ", a las " + "%02d:%02d".formatted(
                free.getHour(), free.getMinute())).endsWith("¿Te la reservo?");
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, customer(), Instant.now())).as("sin pulsar, nada").isEmpty();
        text(buttonReply(summary.buttons().getFirst().id()));
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, customer(), Instant.now())).singleElement()
                .satisfies(a -> assertThat(LocalDateTime.ofInstant(a.interval().start(), MADRID)).isEqualTo(free));
        List<String> events = events();
        events.forEach(line -> assertThat(EventSchemas.errors(line)).as(line).isEmpty());
        assertThat(events).anyMatch(e -> e.contains("\"paso\":\"propuesta\"") && e.contains("\"entrada\":\"texto\"")
                && e.contains("\"entendio_servicio\":true,\"entendio_dia\":true,\"entendio_hora\":true"));
        assertNoPersonalDataInLogs();
        // La agenda de los tests es la misma en cada ejecución contra el emulador: se devuelve el hueco, que si no
        // el lunes se llena a base de repetir este test (visto el 29/10/2026).
        OutgoingMessage.Buttons cancel = buttons(text("Quiero cancelar mi cita"));
        text(buttonReply(cancel.buttons().getFirst().id()));
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, customer(), Instant.now())).as("hueco devuelto").isEmpty();
    }

    /**
     * La frase del reel: el cliente saluda y pide hueco, y el asistente contesta con el aviso de IA (es su primer
     * mensaje), el saludo corto y la tarjeta de la cita con [Reservar], sin devolver el saludo por separado.
     */
    @Test
    void unaFraseConSaludoLlevaElAvisoDeIaElSaludoYLaTarjeta() throws Exception {
        int aiCalls = claude.calls();
        LocalDateTime free = freeMondaySlot(Duration.ofMinutes(40));

        OutgoingMessage.Buttons card = buttons(text("Hola, ¿tenéis hueco " + mondayAt(free) + " para corte y barba?"));

        assertThat(sent).as("un solo mensaje").hasSize(1);
        assertThat(card.body()).startsWith(AI_NOTICE + "\n\n¡Hola!\n\nCorte y barba (40 min, 20 €)\n")
                .contains(", a las %02d:%02d".formatted(free.getHour(), free.getMinute())).endsWith("¿Te la reservo?");
        assertThat(card.buttons()).extracting(OutgoingMessage.Button::title).containsExactly("Reservar", "Otra hora", "No, gracias");
        assertThat(claude.calls()).as("la tarjeta no gasta IA").isEqualTo(aiCalls);
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, customer(), Instant.now())).as("sin pulsar, nada").isEmpty();
        List<String> events = events();
        events.forEach(line -> assertThat(EventSchemas.errors(line)).as(line).isEmpty());
        assertThat(events).anyMatch(e -> e.contains("\"evento\":\"atencion\"") && e.contains("\"motivo\":\"cita\""));
        assertNoPersonalDataInLogs();
    }

    /** La misma frase sin «Hola, »: el aviso de IA y la tarjeta, sin saludo. */
    @Test
    void laMismaFraseSinSaludoLlevaElAvisoDeIaYLaTarjetaSinSaludo() throws Exception {
        LocalDateTime free = freeMondaySlot(Duration.ofMinutes(40));

        OutgoingMessage.Buttons card = buttons(text("¿Tenéis hueco " + mondayAt(free) + " para corte y barba?"));

        assertThat(card.body()).startsWith(AI_NOTICE + "\n\nCorte y barba (40 min, 20 €)\n").endsWith("¿Te la reservo?");
        assertThat(card.body()).doesNotContain("¡Hola!", "¡Buenas");
        assertThat(card.buttons().getFirst().title()).isEqualTo("Reservar");
    }

    /** El saludo corto devuelve el que ha dicho el cliente: «Buenas tardes» recibe «¡Buenas tardes!». */
    @Test
    void buenasTardesRecibeBuenasTardes() throws Exception {
        LocalDateTime free = freeMondaySlot(Duration.ofMinutes(40));

        OutgoingMessage.Buttons card = buttons(text("Buenas tardes, ¿tenéis hueco " + mondayAt(free) + " para corte y barba?"));

        assertThat(card.body()).startsWith(AI_NOTICE + "\n\n¡Buenas tardes!\n\nCorte y barba (40 min, 20 €)\n");
    }

    /** El aviso de IA se da una vez: en el segundo mensaje, con saludo, la respuesta empieza por el saludo. */
    @Test
    void enElSegundoMensajeElSaludoVaSinAvisoDeIa() throws Exception {
        LocalDateTime free = freeMondaySlot(Duration.ofMinutes(40));
        String when = mondayAt(free) + " para corte y barba?";
        assertThat(buttons(text("¿Tenéis hueco " + when)).body()).startsWith(AI_NOTICE);

        OutgoingMessage.Buttons second = buttons(text("Hola, ¿tenéis hueco " + when));

        assertThat(second.body()).startsWith("¡Hola!\n\nCorte y barba (40 min, 20 €)\n").doesNotContain("asistente virtual");
        assertThat(second.buttons().getFirst().title()).isEqualTo("Reservar");
    }

    /** Con «Hola, » delante, lo que no es de cita sigue en manos de la IA y PERSONA da el traspaso de siempre. */
    @Test
    void elSaludoNoCambiaLaIaNiElTraspaso() throws Exception {
        claude.replyingWith("Claro, te cuento lo que necesites.");
        assertThat(text("Hola, ¿cuánto cuesta un corte?")).isEqualTo(new OutgoingMessage.Text(
                AI_NOTICE + "\n\nClaro, te cuento lo que necesites."));

        assertThat(text("Hola, PERSONA").body()).doesNotContain("¡Hola!").contains("una persona");
    }

    @Test
    void laDoblePulsacionNoReservaDosVecesNiContestaDosVeces() throws Exception {
        OutgoingMessage.Buttons summary = proposeFirstSlot();
        String confirm = summary.buttons().getFirst().id();

        buttonReply(confirm);
        int before = sent.size();
        deliver(interactive(phone, wamid(), "button_reply", confirm));

        assertThat(sent).hasSize(before);
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, customer(), Instant.now())).hasSize(1);
    }

    /** El negocio contesta a mano: ni el texto ni la pulsación de un resumen anterior tienen efecto ni respuesta. */
    @Test
    void enPausaUnaPulsacionNoReservaNiContesta() throws Exception {
        OutgoingMessage.Buttons summary = proposeFirstSlot();
        deliver(echo(phone, wamid()));
        int before = sent.size();

        deliver(interactive(phone, wamid(), "button_reply", summary.buttons().getFirst().id()));
        deliver(message(phone, wamid(), "quiero cita"));

        assertThat(sent).hasSize(before);
        assertThat(agenda.upcoming(AgendaFixtures.CENTRO, customer(), Instant.now())).isEmpty();
        assertThat(events()).anyMatch(e -> e.contains("\"evento\":\"pausa_negocio\"") && e.contains("\"tipo\":\"mensaje_silenciado\""));
    }

    @Test
    void siLaIaAfirmaUnaCitaNoSeEnviaYSaleElMenu() throws Exception {
        claude.replyingWith("¡Hecho! Te he reservado mañana a las cinco.");

        OutgoingMessage reply = last(message(phone, wamid(), "¿Me guardas lo de siempre para mañana a las cinco?"));

        assertThat(reply).isInstanceOf(OutgoingMessage.ListMenu.class);
        assertThat(sent).noneMatch(s -> s.message().body().contains("Te he reservado"));
        assertThat(events()).anyMatch(e -> e.contains("\"evento\":\"cita\"") && e.contains("\"entrada\":\"guarda_ia\""));
    }

    @Test
    void unNegocioSinAgendaContestaComoSiempreAUnaPulsacion() throws Exception {
        deliver(interactive(phone, wamid(), "button_reply", "v1|menu|pedir").replace(JD_NUMBER, NORA_NUMBER));

        assertThat(sent).singleElement().satisfies(s -> {
            assertThat(s.phoneNumberId()).isEqualTo(NORA_NUMBER);
            assertThat(s.message()).isEqualTo(new OutgoingMessage.Text(
                    "Solo sé leer mensajes escritos. ¿Me lo escribes? Te contesto al momento."));
        });
    }

    protected AgendaCustomer customer() {
        ContactId contact = new ContactId(phone);
        return new AgendaCustomer(pseudonymizer.pseudonymOf(AgendaFixtures.CENTRO, contact), contact);
    }

    /** «el lunes a las 17:15»: el hueco libre dicho como lo escribiría el cliente. */
    private static String mondayAt(LocalDateTime free) {
        return "el lunes a las %d:%02d".formatted(free.getHour(), free.getMinute());
    }

    private OutgoingMessage.Buttons proposeFirstSlot() throws Exception {
        OutgoingMessage.ListMenu services = list(text("cita"));
        OutgoingMessage.Buttons suggestion = buttons(listReply(services.rows().getFirst().id()));
        return buttons(buttonReply(suggestion.buttons().getFirst().id()));
    }

    /**
     * Una hora libre del lunes que viene (dicho en lunes, «el lunes» es el de la semana que viene) en la agenda
     * que comparten los tests, por la tarde.
     */
    private LocalDateTime freeMondaySlot(Duration length) {
        LocalDate monday = LocalDate.now(MADRID).with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        Interval day = new Interval(monday.atStartOfDay(MADRID).toInstant(), monday.plusDays(1).atStartOfDay(MADRID).toInstant());
        List<BusyInterval> busy = agenda.busy(AgendaFixtures.CENTRO, "p01", day);
        for (LocalDateTime start = monday.atTime(15, 30); !start.plus(length).isAfter(monday.atTime(20, 0));
                start = start.plusMinutes(15)) {
            Interval slot = new Interval(start.atZone(MADRID).toInstant(), start.plus(length).atZone(MADRID).toInstant());
            if (busy.stream().noneMatch(b -> b.interval().overlaps(slot))) {
                return start;
            }
        }
        throw new IllegalStateException("El lunes que viene no queda ninguna hora libre en la agenda de los tests");
    }

    private OutgoingMessage text(String body) throws Exception {
        return last(message(phone, wamid(), body));
    }

    private OutgoingMessage listReply(String id) throws Exception {
        return last(interactive(phone, wamid(), "list_reply", id));
    }

    private OutgoingMessage buttonReply(String id) throws Exception {
        return last(interactive(phone, wamid(), "button_reply", id));
    }

    private OutgoingMessage last(String webhook) throws Exception {
        int before = sent.size();
        deliver(webhook);
        assertThat(sent).as("una respuesta por mensaje").hasSize(before + 1);
        return sent.getLast().message();
    }

    protected void deliver(String json) throws Exception {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        mvc.perform(post("/webhook/whatsapp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .header("X-Hub-Signature-256", "sha256=" + HexFormat.of().formatHex(new WebhookSignatureVerifier(APP_SECRET).hmac(body))))
                .andExpect(status().isOk());
    }

    protected List<String> events() {
        return appender.list.stream()
                .filter(event -> event.getLoggerName().equals("asistente.eventos"))
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    protected String wamids() {
        return wamids.toString();
    }

    private void assertNoPersonalDataInLogs() {
        String logs = String.join("\n", appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
        assertThat(logs).doesNotContain(phone, "Lucía", "corte de pelo", "para un corte", "v1|ok|", "v1|hora|",
                        "Corte caballero", "tenéis hueco", "cuánto cuesta")
                .doesNotContainPattern("\\d{9,}");
        wamids.toString().lines().forEach(wamid -> assertThat(logs).doesNotContain(wamid));
    }

    /** Como los de Meta: «wamid.HBgL» + el teléfono en base64 + bytes al azar. */
    protected String wamid() {
        String wamid = "wamid.HBgL" + Base64.getEncoder().withoutPadding().encodeToString(phone.getBytes(StandardCharsets.UTF_8))
                + "FQIAEhgg" + UUID.randomUUID().toString().replace("-", "").toUpperCase();
        wamids.append(wamid).append('\n');
        return wamid;
    }

    private static long count(List<String> events, String fragment) {
        return events.stream().filter(e -> e.contains(fragment)).count();
    }

    private static OutgoingMessage.ListMenu list(OutgoingMessage message) {
        return (OutgoingMessage.ListMenu) message;
    }

    private static OutgoingMessage.Buttons buttons(OutgoingMessage message) {
        return (OutgoingMessage.Buttons) message;
    }

    private static OutgoingMessage.Text text(OutgoingMessage message) {
        return (OutgoingMessage.Text) message;
    }

    static String message(String from, String wamid, String text) {
        return envelope(from, """
                {"from": "%s", "id": "%s", "timestamp": "%d", "type": "text", "text": {"body": "%s"}}"""
                .formatted(from, wamid, Instant.now().getEpochSecond(), text));
    }

    /** Pulsación con la forma de la documentación de Meta, con el contexto del mensaje al que responde. */
    static String interactive(String from, String wamid, String type, String id) {
        return envelope(from, """
                {"context": {"from": "34960000000", "id": "wamid.contexto"}, "from": "%s", "id": "%s", "timestamp": "%d",
                 "type": "interactive", "interactive": {"type": "%s", "%s": {"id": "%s", "title": "Título"}}}"""
                .formatted(from, wamid, Instant.now().getEpochSecond(), type, type, id));
    }

    private static String envelope(String from, String message) {
        return """
                {"object": "whatsapp_business_account", "entry": [{"id": "100000000000999", "changes": [{
                  "field": "messages", "value": {"messaging_product": "whatsapp",
                  "metadata": {"display_phone_number": "34960000000", "phone_number_id": "%s"},
                  "contacts": [{"profile": {"name": "Lucía"}, "wa_id": "%s"}],
                  "messages": [%s]}}]}]}
                """.formatted(JD_NUMBER, from, message);
    }

    /** Eco del negocio contestando a mano desde su app (coexistencia). */
    static String echo(String to, String wamid) {
        return """
                {"object": "whatsapp_business_account", "entry": [{"id": "100000000000999", "changes": [{
                  "field": "smb_message_echoes", "value": {"messaging_product": "whatsapp",
                  "metadata": {"display_phone_number": "34960000000", "phone_number_id": "%s"},
                  "message_echoes": [{"from": "34960000000", "to": "%s", "id": "%s", "timestamp": "%d", "type": "text",
                                      "text": {"body": "Te llamo ahora"}}]}}]}]}
                """.formatted(JD_NUMBER, to, wamid, Instant.now().getEpochSecond());
    }

    /** El emisor de los tests: guarda texto, botones y listas. */
    static WhatsAppSender recordingSender(List<Sent> sent) {
        return new WhatsAppSender() {
            @Override
            public Optional<String> sendText(Business business, ContactId to, String text) {
                return sendInteractive(business, to, new OutgoingMessage.Text(text));
            }

            @Override
            public Optional<String> sendInteractive(Business business, ContactId to, OutgoingMessage message) {
                sent.add(new Sent(business.phoneNumberId(), to, message));
                return Optional.of("wamid.salida." + UUID.randomUUID());
            }
        };
    }

    static List<Sent> sentList() {
        return new CopyOnWriteArrayList<>();
    }
}
