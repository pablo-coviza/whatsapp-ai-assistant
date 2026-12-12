package com.pablocoviza.assistant.driving.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.pablocoviza.assistant.application.port.out.DemoProfileRepository;
import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.DemoProfile;
import com.pablocoviza.assistant.domain.model.OutgoingMessage;
import com.pablocoviza.assistant.support.EventSchemas;
import com.pablocoviza.assistant.support.FakeAiProvider;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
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
 * La demo por contacto de punta a punta por el webhook firmado (docs/demo-por-contacto.md), con el perfil de
 * src/test/resources/demos/peluqueria-lola.yml escrito en el repositorio de perfiles como lo escribe el script: quien manda
 * «DEMO-peluqueria-lola» al número de Barbería Norte recibe el saludo, y desde entonces la IA y la cita van con la ficha de
 * Peluquería Lola; otro contacto sigue con Barbería Norte. Con los almacenes en memoria y con el emulador de Firestore (las
 * dos subclases). Cada evento se valida contra su esquema y en el log no aparecen ni el teléfono ni el texto.
 */
abstract class DemoScenarios {

    static final String APP_SECRET = "secreto-de-prueba";
    /** El número de la demo pública (Barbería Norte, demo: true en application-demo.yml). */
    static final String NORTE_NUMBER = "1234567892";
    static final String LOLA_BUSINESS = "demo-peluqueria-lola";
    private static final Path LOLA_PROFILE = Path.of("src/test/resources/demos/peluqueria-lola.yml");
    private static final Path SOL_PROFILE = Path.of("src/test/resources/demos/autoescuela-sol.yml");
    /** El saludo de una demo con agenda (Peluquería Lola lleva la de pruebas) y el de una sin ella (Autoescuela Sol). */
    private static final String GREETING = "Esto es una demo de tu asistente: pregúntame lo que te preguntan tus clientes o pide una cita.";
    private static final String GREETING_WITHOUT_AGENDA = "Esto es una demo de tu asistente: pregúntame lo que te preguntan tus clientes.";

    @Autowired
    private WhatsAppWebhookController controller;

    @Autowired
    private List<Sent> sent;

    @Autowired
    private FakeAiProvider claude;

    @Autowired
    private DemoProfileRepository profiles;

    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    protected final String phone = "3469" + (1_000_000 + new Random().nextInt(9_000_000));
    private MockMvc mvc;

    /** Lo enviado al cliente: por qué número, con qué negocio y con qué mensaje. */
    record Sent(String phoneNumberId, String business, ContactId to, OutgoingMessage message) {

        String text() {
            return message instanceof OutgoingMessage.Text text ? text.body() : message.toString();
        }
    }

    @BeforeEach
    void setUp() throws IOException {
        sent.clear();
        claude.replyingWith(null);
        // El perfil, antes de que nadie pregunte por él: una consulta sin perfil se recuerda 60 s.
        profiles.save(new DemoProfile("peluqueria-lola", 1, Files.readString(LOLA_PROFILE, StandardCharsets.UTF_8),
                Instant.now()));
        appender.start();
        root.addAppender(appender);
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @AfterEach
    void tearDown() {
        root.detachAppender(appender);
    }

    @Test
    void elCodigoActivaLaDemoYDesdeEntoncesLaIaSigueLaFichaDelPerfil() throws Exception {
        int aiCalls = claude.calls();

        deliver(message(phone, wamid(), "DEMO-peluqueria-lola"));

        assertThat(sent).singleElement().satisfies(greeting -> {
            assertThat(greeting.phoneNumberId()).as("sale por el número de la demo").isEqualTo(NORTE_NUMBER);
            assertThat(greeting.business()).isEqualTo(LOLA_BUSINESS);
            assertThat(greeting.text()).startsWith("Hola, soy el asistente virtual con IA de Peluquería Lola.")
                    .endsWith("\n\n" + GREETING);
        });
        assertThat(claude.calls()).as("el saludo es fijo: sin IA").isEqualTo(aiCalls);

        deliver(message(phone, wamid(), "¿Cuánto cuesta un corte de mujer?"));

        assertThat(claude.calls()).isEqualTo(aiCalls + 1);
        assertThat(claude.lastRequest().instructions()).startsWith("Eres el asistente de WhatsApp de Peluquería Lola")
                .contains("- Corte mujer: 45 min, 25 €").doesNotContain("Barbería Norte");
        assertThat(sent).hasSize(2);
        assertThat(sent.getLast().business()).isEqualTo(LOLA_BUSINESS);
        assertThat(sent.getLast().phoneNumberId()).isEqualTo(NORTE_NUMBER);
        assertThat(sent.getLast().text()).as("el aviso de IA ya se dio con el saludo").isEqualTo("respuesta de claude-vertex");

        List<String> events = events();
        events.forEach(line -> assertThat(EventSchemas.errors(line)).as(line).isEmpty());
        assertThat(count(events, "\"evento\":\"mensaje_recibido\"")).isEqualTo(2)
                .isEqualTo(count(events, "\"evento\":\"atencion\""));
        assertThat(events).filteredOn(e -> e.contains("\"evento\":\"atencion\"")).hasSize(2).allSatisfy(e ->
                assertThat(e).contains("\"negocio\":\"" + LOLA_BUSINESS + "\""));
        assertThat(events).filteredOn(e -> e.contains("\"evento\":\"mensaje_recibido\"")).allSatisfy(e ->
                assertThat(e).contains("\"negocio\":\"" + LOLA_BUSINESS + "\""));
        // El cuadre de docs/eventos-v1.md: atencion demo_saludo (v9) <-> whatsapp_envio fija_demo (v7).
        assertThat(events).anyMatch(e -> e.contains("\"evento\":\"atencion\",\"schema_version\":9")
                && e.contains("\"motivo\":\"demo_saludo\"") && e.contains("\"resultado\":\"fija\""));
        assertThat(events).anyMatch(e -> e.contains("\"evento\":\"whatsapp_envio\",\"schema_version\":7")
                && e.contains("\"motivo\":\"fija_demo\"") && e.contains("\"resultado\":\"aceptado\""));
        assertThat(events).filteredOn(e -> e.contains("\"evento\":\"whatsapp_envio\"")).allSatisfy(e ->
                assertThat(e).contains("\"negocio\":\"" + LOLA_BUSINESS + "\""));
        assertNoPersonalDataInLogs();
    }

    @Test
    void laCitaDeLaDemoVaPorLaAgendaDelPerfilSinGastarIa() throws Exception {
        deliver(message(phone, wamid(), "DEMO-peluqueria-lola"));
        sent.clear();
        int aiCalls = claude.calls();

        deliver(message(phone, wamid(), "cita"));

        assertThat(claude.calls()).as("la cita no gasta IA").isEqualTo(aiCalls);
        assertThat(sent).singleElement().satisfies(menu -> {
            assertThat(menu.business()).isEqualTo(LOLA_BUSINESS);
            assertThat(menu.message()).isNotInstanceOf(OutgoingMessage.Text.class);
            assertThat(menu.text()).contains("Corte mujer").contains("Tinte");
        });
        events().forEach(line -> assertThat(EventSchemas.errors(line)).as(line).isEmpty());
    }

    @Test
    void otroContactoSinCodigoSigueHablandoConBarberiaNorte() throws Exception {
        deliver(message(phone, wamid(), "DEMO-peluqueria-lola"));
        String other = "3468" + (1_000_000 + new Random().nextInt(9_000_000));
        sent.clear();

        deliver(message(other, wamid(), "¿Qué servicios tenéis?"));

        assertThat(claude.lastRequest().instructions()).startsWith("Eres el asistente de Barbería Norte");
        assertThat(sent).singleElement().satisfies(reply -> {
            assertThat(reply.business()).isEqualTo("barberia-norte");
            assertThat(reply.text()).startsWith("Hola, soy el asistente virtual con IA de Barbería Norte.");
        });
        List<String> events = events();
        assertThat(events).filteredOn(e -> e.contains("\"evento\":\"atencion\"")).last().satisfies(e ->
                assertThat(e).contains("\"negocio\":\"barberia-norte\""));
    }

    @Test
    void unCodigoDeUnPerfilQueNoExisteSeAtiendeComoCualquierOtroMensaje() throws Exception {
        deliver(message(phone, wamid(), "DEMO-no-existe"));

        assertThat(claude.lastRequest().instructions()).startsWith("Eres el asistente de Barbería Norte");
        assertThat(sent).singleElement().satisfies(reply -> assertThat(reply.business()).isEqualTo("barberia-norte"));
        assertThat(events()).filteredOn(e -> e.contains("\"evento\":\"atencion\"")).singleElement().satisfies(e ->
                assertThat(e).contains("\"motivo\":\"ia\"").doesNotContain("demo_saludo"));
    }

    /**
     * Un perfil subido hace más de 30 días (assistant.demo.profile-ttl) es como uno borrado: su código no abre nada y el
     * mensaje lo contesta Barbería Norte. Otro id que el de los demás escenarios: la caché de perfiles es del contexto.
     */
    @Test
    void elCodigoDeUnPerfilSubidoHaceMasDe30DiasNoAbreNada() throws Exception {
        String yaml = Files.readString(LOLA_PROFILE, StandardCharsets.UTF_8).replace("- id: peluqueria-lola",
                "- id: peluqueria-vieja");
        profiles.save(new DemoProfile("peluqueria-vieja", 1, yaml, Instant.now().minus(Duration.ofDays(31))));

        deliver(message(phone, wamid(), "Hola, quiero ver mi demo: DEMO-peluqueria-vieja"));

        assertThat(claude.lastRequest().instructions()).startsWith("Eres el asistente de Barbería Norte");
        assertThat(sent).singleElement().satisfies(reply -> assertThat(reply.business()).isEqualTo("barberia-norte"));
        assertThat(events()).filteredOn(e -> e.contains("\"evento\":\"atencion\"")).singleElement().satisfies(e ->
                assertThat(e).contains("\"motivo\":\"ia\"").contains("\"negocio\":\"barberia-norte\"")
                        .doesNotContain("demo_saludo"));
    }

    /**
     * El enlace deja escrita una frase con el código al final (demo-prd.sh), y se envía tal cual: abre la demo sin IA. Y a
     * Pablo le llega el aviso de que alguien la ha abierto (en el log, AVISO_OPERADOR; en producción, también a su correo).
     */
    @Test
    void laFraseDelEnlaceAbreLaDemoYAvisaAPablo() throws Exception {
        int aiCalls = claude.calls();

        deliver(message(phone, wamid(), "Hola, quiero ver mi demo: DEMO-peluqueria-lola"));

        assertThat(claude.calls()).isEqualTo(aiCalls);
        assertThat(sent).singleElement().satisfies(greeting -> {
            assertThat(greeting.business()).isEqualTo(LOLA_BUSINESS);
            assertThat(greeting.text()).endsWith("\n\n" + GREETING);
        });
        assertThat(appender.list).filteredOn(event -> event.getFormattedMessage().startsWith("AVISO_OPERADOR"))
                .singleElement().satisfies(event -> assertThat(event.getFormattedMessage())
                        .startsWith("AVISO_OPERADOR negocio=demo-peluqueria-lola tipo=demo_abierta Alguien ha abierto la demo"
                                + " de Peluquería Lola")
                        .doesNotContain(phone));
        events().forEach(line -> assertThat(EventSchemas.errors(line)).as(line).isEmpty());
        assertNoPersonalDataInLogs();
    }

    /** Una demo sin agenda (una autoescuela, 6/11/2026) saluda sin invitar a pedir una cita: no la reserva. */
    @Test
    void unaDemoSinAgendaSaludaSinOfrecerCita() throws Exception {
        profiles.save(new DemoProfile("autoescuela-sol", 1, Files.readString(SOL_PROFILE, StandardCharsets.UTF_8),
                Instant.now()));

        deliver(message(phone, wamid(), "Hola, quiero ver mi demo: DEMO-autoescuela-sol"));

        assertThat(sent).singleElement().satisfies(greeting -> {
            assertThat(greeting.business()).isEqualTo("demo-autoescuela-sol");
            assertThat(greeting.text()).startsWith("Hola, soy el asistente virtual con IA de Autoescuela Sol.")
                    .endsWith("\n\n" + GREETING_WITHOUT_AGENDA).doesNotContain("cita");
        });
        assertNoPersonalDataInLogs();
    }

    /**
     * En la demo, PERSONA (o una pregunta que la IA no sabe) no calla al asistente: sale el texto de la demo, que cuenta
     * qué haría de verdad, y el siguiente mensaje lo contesta la IA. El evento es fija, con el motivo de siempre.
     */
    @Test
    void enLaDemoPersonaNoCallaAlAsistenteYLoCuenta() throws Exception {
        deliver(message(phone, wamid(), "DEMO-peluqueria-lola"));
        sent.clear();
        int aiCalls = claude.calls();

        deliver(message(phone, wamid(), "PERSONA"));
        deliver(message(phone, wamid(), "¿Cuánto cuesta un corte de mujer?"));

        assertThat(sent).hasSize(2);
        assertThat(sent.getFirst().text()).contains("En el asistente de verdad, aquí te avisaría por correo")
                .contains("Como es una demo, sigo aquí").doesNotContain("¡");
        assertThat(sent.getFirst().business()).isEqualTo(LOLA_BUSINESS);
        assertThat(claude.calls()).as("la pregunta de después va a la IA: no hay pausa").isEqualTo(aiCalls + 1);
        assertThat(sent.getLast().text()).isEqualTo("respuesta de claude-vertex");
        List<String> events = events();
        events.forEach(line -> assertThat(EventSchemas.errors(line)).as(line).isEmpty());
        assertThat(events).anyMatch(e -> e.contains("\"evento\":\"atencion\"") && e.contains("\"motivo\":\"persona\"")
                && e.contains("\"resultado\":\"fija\"") && e.contains("\"negocio\":\"" + LOLA_BUSINESS + "\""));
        assertThat(events).noneMatch(e -> e.contains("\"evento\":\"pausa_negocio\""));
        assertThat(events).anyMatch(e -> e.contains("\"evento\":\"whatsapp_envio\"") && e.contains("\"motivo\":\"fija_persona\""));
        assertNoPersonalDataInLogs();
    }

    /** Un código mandado al número de otro negocio no hace nada: la demo solo vive en el número de la demo. */
    @Test
    void enElNumeroDeOtroNegocioElCodigoEsUnMensajeMas() throws Exception {
        deliver(message(phone, wamid(), "DEMO-peluqueria-lola").replace(NORTE_NUMBER, "1234567890"));

        assertThat(claude.lastRequest().instructions()).startsWith("Eres el asistente de Estudio Nora");
        assertThat(sent).singleElement().satisfies(reply -> {
            assertThat(reply.business()).isEqualTo("estudio-nora");
            assertThat(reply.phoneNumberId()).isEqualTo("1234567890");
        });
    }

    protected void deliver(String json) throws Exception {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        mvc.perform(post("/webhook/whatsapp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .header("X-Hub-Signature-256", "sha256=" + HexFormat.of().formatHex(new WebhookSignatureVerifier(APP_SECRET).hmac(body))))
                .andExpect(status().isOk());
    }

    protected String wamid() {
        return "wamid.HBgL" + UUID.randomUUID().toString().replace("-", "").toUpperCase();
    }

    protected List<String> events() {
        return appender.list.stream()
                .filter(event -> event.getLoggerName().equals("asistente.eventos"))
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    protected static long count(List<String> lines, String fragment) {
        return lines.stream().filter(line -> line.contains(fragment)).count();
    }

    protected static String message(String from, String wamid, String text) {
        return """
                {"object": "whatsapp_business_account", "entry": [{"id": "100000000000999", "changes": [{
                  "field": "messages", "value": {"messaging_product": "whatsapp",
                  "metadata": {"display_phone_number": "34960000000", "phone_number_id": "%s"},
                  "contacts": [{"profile": {"name": "Lucía"}, "wa_id": "%s"}],
                  "messages": [{"from": "%s", "id": "%s", "timestamp": "%d", "type": "text", "text": {"body": "%s"}}]}}]}]}
                """.formatted(NORTE_NUMBER, from, from, wamid, Instant.now().getEpochSecond(), text);
    }

    private void assertNoPersonalDataInLogs() {
        String logs = String.join("\n", appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
        assertThat(logs).doesNotContain(phone, "Lucía", "cuesta un corte", "DEMO-peluqueria-lola")
                .doesNotContainPattern("\\d{9,}");
    }

    static WhatsAppSender recordingSender(List<Sent> sent) {
        return new WhatsAppSender() {
            @Override
            public Optional<String> sendText(Business business, ContactId to, String text) {
                return sendInteractive(business, to, new OutgoingMessage.Text(text));
            }

            @Override
            public Optional<String> sendInteractive(Business business, ContactId to, OutgoingMessage message) {
                sent.add(new Sent(business.phoneNumberId(), business.id().value(), to, message));
                return Optional.of("wamid.salida." + UUID.randomUUID());
            }
        };
    }

    static List<Sent> sentList() {
        return new CopyOnWriteArrayList<>();
    }
}
