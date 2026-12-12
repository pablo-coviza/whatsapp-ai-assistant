package com.pablocoviza.assistant.driving.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.StackTraceElementProxy;
import ch.qos.logback.core.read.ListAppender;
import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.support.EventSchemas;
import com.pablocoviza.assistant.support.FakeAiProvider;
import com.pablocoviza.assistant.support.SameThreadExecutorService;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * Test de privacidad (invariante I11 del plan): por todos los caminos, también
 * los de error, en el log no aparecen teléfonos, wamid (llevan el teléfono en
 * base64), texto de los clientes ni respuestas. Ni 9 dígitos seguidos, que es
 * lo que busca la revisión diaria.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "assistant.quotas.max-messages-per-contact-per-day=2"})
@ActiveProfiles("test")
class PrivacyLogTest {

    private static final String APP_SECRET = "secreto-de-prueba";
    private static final String PHONE_NUMBER_ID = "1234567890";
    private static final String NORMAL = "34611111111";
    private static final String DELAYED = "34622222222";
    private static final String AI_DOWN = "34633333333";
    private static final String SEND_FAILS = "34644444444";
    private static final String AUDIO = "34655555555";
    private static final String BUSINESS_REPLIED = "34666666666";
    /** El teléfono que trae el account_update (value.phone_number), con el «+» de Meta, y el del mensaje que se silencia. */
    private static final String ACCOUNT_PHONE = "+34677777777";
    private static final String DISCONNECTED = "34688888888";
    private static final String HISTORY_PHONE = "34699999000";
    private static final String SYNC_PHONE = "34699999111";
    private static final List<String> PHONES = List.of(NORMAL, DELAYED, AI_DOWN, SEND_FAILS, AUDIO, BUSINESS_REPLIED,
            ACCOUNT_PHONE, "34677777777", "677777777", DISCONNECTED, HISTORY_PHONE, SYNC_PHONE);
    private static final String TEXT = "Hola, soy Lucía y quiero cita para el tinte";

    @Autowired
    private WhatsAppWebhookController controller;

    @Autowired
    private FakeAiProvider claude;

    @Autowired
    private FakeAiProvider gemini;

    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    private final StringBuilder wamids = new StringBuilder();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        appender.start();
        root.addAppender(appender);
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @AfterEach
    void tearDown() {
        root.detachAppender(appender);
    }

    @Test
    void ningunCaminoEscribeDatosPersonalesEnElLog() throws Exception {
        String first = message(NORMAL, wamid(NORMAL), Instant.now(), "text", TEXT);
        deliver(first);
        deliver(first); // reenvío de Meta
        deliver(message(NORMAL, wamid(NORMAL), Instant.now(), "text", TEXT));
        deliver(message(NORMAL, wamid(NORMAL), Instant.now(), "text", TEXT)); // pasa el límite diario
        deliver(message(DELAYED, wamid(DELAYED), Instant.now().minus(Duration.ofHours(30)), "text", TEXT));
        claude.thenFail().thenFail();
        gemini.thenFail();
        deliver(message(AI_DOWN, wamid(AI_DOWN), Instant.now(), "text", TEXT));
        deliver(message(SEND_FAILS, wamid(SEND_FAILS), Instant.now(), "text", TEXT));
        deliver(message(AUDIO, wamid(AUDIO), Instant.now(), "audio", null));
        deliver(message("+34 699 999 999", wamid(NORMAL), Instant.now(), "text", TEXT)); // remitente no válido
        deliver(message(NORMAL, wamid(NORMAL), Instant.now(), "text", TEXT).replace(PHONE_NUMBER_ID, "999"));
        deliver("{\"roto\": \"" + NORMAL + "\""); // JSON firmado pero ilegible
        // El negocio contesta a mano (eco con su texto y el teléfono del cliente) y el cliente vuelve a escribir.
        deliver(echo(BUSINESS_REPLIED, wamid(BUSINESS_REPLIED)));
        deliver(history(BUSINESS_REPLIED, wamid(BUSINESS_REPLIED))); // la forma real, con nombres y texto
        deliver(message(BUSINESS_REPLIED, wamid(BUSINESS_REPLIED), Instant.now(), "text", TEXT)); // silenciado por la pausa
        deliver(statusUpdate(NORMAL, wamid(NORMAL), "delivered", ""));
        deliver(statusUpdate(NORMAL, wamid(NORMAL), "failed", ", \"errors\": [{\"code\": 131047, \"title\": \"Re-engagement message\","
                + " \"message\": \"No se pudo entregar a " + NORMAL + "\", \"error_data\": {\"details\": \"" + TEXT + "\"}}]"));
        mvc.perform(post("/webhook/whatsapp").contentType(MediaType.APPLICATION_JSON)
                .content(message(NORMAL, wamid(NORMAL), Instant.now(), "text", TEXT))
                .header("X-Hub-Signature-256", "sha256=00"));

        // Coexistencia: el historial y la sincronización de contactos se descartan sin leerlos (con nombres, teléfonos y
        // texto), y el negocio desconecta la app: el aviso lleva su teléfono, y el siguiente mensaje no se contesta.
        deliver(history(HISTORY_PHONE, wamid(HISTORY_PHONE)));
        deliver(stateSync(SYNC_PHONE));
        deliver(accountUpdate("PARTNER_REMOVED", ", \"disconnection_info\": {\"reason\": \"ACCOUNT_DISCONNECTED\","
                + " \"initiated_by\": \"USER\"}"));
        deliver(accountUpdate("PARTNER_REMOVED", "")); // el mismo día: no repite los avisos
        deliver(message(DISCONNECTED, wamid(DISCONNECTED), Instant.now(), "text", TEXT)); // silenciado: número desconectado
        deliver(accountUpdate("ACCOUNT_RECONNECTED", ""));
        deliver(accountUpdate("ACCOUNT_VIOLATION", ", \"violation_info\": {\"type\": \"ALCOHOL_DRUGS_OR_VAPES\"}"));
        // Una cuenta que no es de ningún negocio: su id va al log, pero en grupos de cuatro (nunca 9 dígitos seguidos).
        deliver(accountUpdate("PARTNER_REMOVED", "").replace("\"waba_id\": \"100000000000999\"", "\"waba_id\": \"1000000000000005\""));

        String logs = String.join("\n", appender.list.stream().map(PrivacyLogTest::render).toList());

        // Los caminos se han recorrido de verdad.
        assertThat(logs).contains("tipo=limite_diario", "tipo=retraso", "tipo=ia_caida",
                "Error atendiendo el mensaje v1:", "descartado por datos no válidos", "número no registrado",
                "JSON no válido", "firma no válida", "tipo=numero_desconectado", "tipo=asistente_desconectado",
                "tipo=numero_reconectado", "tipo=cuenta_sin_negocio",
                "account_update de una cuenta sin negocio: cuenta=1000-0000-0000-0005 origen=waba_info event=PARTNER_REMOVED",
                "account_update con un event que el asistente no conoce: event=ACCOUNT_VIOLATION");
        // Los recuentos por campo del webhook, sin nombres de campos desconocidos ni contenido.
        assertThat(logs).contains("Webhook recibido: messages=0 statuses=0 smb_message_echoes=0 account_update=0 history=1"
                + " smb_app_state_sync=0 otros=0", "smb_message_echoes=0 account_update=0 history=0 smb_app_state_sync=1 otros=0",
                "smb_message_echoes=0 account_update=1 history=0 smb_app_state_sync=0 otros=0");
        assertThat(logs).doesNotContain("Te esperamos");
        assertThat(logs).doesNotContainPattern("\\d{9,}")
                .doesNotContain("HBgL", "wamid", "Lucía", "tinte", "respuesta de", "699 999 999", "Marta", "Ruiz", "Pérez",
                        "ALCOHOL", "Hola, soy", "+34");
        PHONES.forEach(phone -> assertThat(logs).doesNotContain(phone));

        // Cada evento real cumple su JSON Schema, y hay exactamente un atencion por mensaje_recibido.
        List<String> events = appender.list.stream()
                .filter(event -> event.getLoggerName().equals("asistente.eventos"))
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
        events.forEach(line -> assertThat(EventSchemas.errors(line)).as(line).isEmpty());
        assertThat(events.stream().filter(line -> line.startsWith("{\"evento\":\"atencion\"")).count())
                .isEqualTo(events.stream().filter(line -> line.startsWith("{\"evento\":\"mensaje_recibido\"")).count())
                .isEqualTo(11);
        assertThat(events).anyMatch(line -> line.startsWith("{\"evento\":\"webhook\"") && line.contains("\"resultado\":\"firma_invalida\""))
                .anyMatch(line -> line.startsWith("{\"evento\":\"cuota\""))
                .anyMatch(line -> line.startsWith("{\"evento\":\"pausa_negocio\"") && line.contains("\"tipo\":\"eco_pausa\""))
                .anyMatch(line -> line.startsWith("{\"evento\":\"pausa_negocio\"") && line.contains("\"tipo\":\"mensaje_silenciado\""))
                .anyMatch(line -> line.startsWith("{\"evento\":\"atencion\"") && line.contains("\"schema_version\":2")
                        && line.contains("\"resultado\":\"silenciado\",\"motivo\":\"pausa_negocio\""))
                .anyMatch(line -> line.contains("\"resultado\":\"error\"") && line.startsWith("{\"evento\":\"whatsapp_envio\""))
                .anyMatch(line -> line.startsWith("{\"evento\":\"whatsapp_estado\"") && line.contains("\"estado\":\"delivered\"")
                        && line.contains("\"tipo_precio\":\"free_customer_service\""))
                .anyMatch(line -> line.startsWith("{\"evento\":\"whatsapp_estado\"") && line.contains("\"codigo_error_meta\":131047"))
                .anyMatch(line -> line.startsWith("{\"evento\":\"atencion\"") && line.contains("\"schema_version\":9")
                        && line.contains("\"resultado\":\"silenciado\",\"motivo\":\"numero_desconectado\""))
                .anyMatch(line -> line.startsWith("{\"evento\":\"whatsapp_cuenta\"") && line.contains("\"tipo\":\"partner_removed\"")
                        && line.contains("\"motivo\":\"account_disconnected\",\"iniciado_por\":\"user\",\"resultado\":\"registrado\""))
                .anyMatch(line -> line.startsWith("{\"evento\":\"whatsapp_cuenta\"") && line.contains("\"tipo\":\"account_reconnected\"")
                        && line.contains("\"resultado\":\"reanudado\""))
                .anyMatch(line -> line.startsWith("{\"evento\":\"whatsapp_cuenta\"") && line.contains("\"tipo\":\"otro\"")
                        && line.contains("\"resultado\":\"ignorado\""))
                .anyMatch(line -> line.startsWith("{\"evento\":\"whatsapp_cuenta\"") && line.contains("\"tipo\":\"partner_removed\"")
                        && line.contains("\"resultado\":\"sin_negocio\""));
        assertThat(events.stream().filter(line -> line.startsWith("{\"evento\":\"whatsapp_cuenta\"")).count()).isEqualTo(5);
        assertThat(wamids.toString().lines()).allSatisfy(wamid -> assertThat(logs).doesNotContain(wamid));
    }

    private void deliver(String json) throws Exception {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        mvc.perform(post("/webhook/whatsapp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .header("X-Hub-Signature-256", sign(body)))
                .andExpect(status().isOk());
    }

    /** Como los de Meta: «wamid.HBgL» + el teléfono en base64 + bytes al azar. */
    private String wamid(String phone) {
        String wamid = "wamid.HBgL" + Base64.getEncoder().withoutPadding().encodeToString(phone.getBytes(StandardCharsets.UTF_8))
                + "FQIAEhgg" + UUID.randomUUID().toString().replace("-", "").toUpperCase();
        wamids.append(wamid).append('\n');
        return wamid;
    }

    private static String message(String from, String wamid, Instant sentAt, String type, String text) {
        String textField = text == null ? "" : ", \"text\": {\"body\": \"%s\"}".formatted(text);
        return """
                {"object": "whatsapp_business_account", "entry": [{"id": "100000000000999", "changes": [{
                  "field": "messages", "value": {"messaging_product": "whatsapp",
                  "metadata": {"display_phone_number": "34960000000", "phone_number_id": "%s"},
                  "contacts": [{"profile": {"name": "Lucía"}, "wa_id": "%s"}],
                  "messages": [{"from": "%s", "id": "%s", "timestamp": "%d", "type": "%s"%s}]}}]}]}
                """.formatted(PHONE_NUMBER_ID, from, from, wamid, sentAt.getEpochSecond(), type, textField);
    }

    /** Eco como los de Meta con coexistencia: to es el teléfono del cliente y lleva el texto que escribió el negocio. */
    private static String echo(String to, String wamid) {
        return """
                {"object": "whatsapp_business_account", "entry": [{"id": "100000000000999", "changes": [{
                  "field": "smb_message_echoes", "value": {"messaging_product": "whatsapp",
                  "metadata": {"display_phone_number": "34960000000", "phone_number_id": "%s"},
                  "message_echoes": [{"from": "34960000000", "to": "%s", "id": "%s", "timestamp": "%d", "type": "text",
                                      "text": {"body": "Te esperamos a las 5, %s"}}]}}]}]}
                """.formatted(PHONE_NUMBER_ID, to, wamid, Instant.now().getEpochSecond(), TEXT);
    }

    /**
     * Campo history como los de Meta (coexistencia): history[].threads[].messages[] con el teléfono del cliente, su
     * nombre y el texto de la conversación vieja. Se descarta sin leer: nada de eso debe salir en un log.
     */
    private static String history(String customer, String wamid) {
        return """
                {"object": "whatsapp_business_account", "entry": [{"id": "100000000000999", "changes": [{
                  "field": "history", "value": {"messaging_product": "whatsapp",
                  "metadata": {"display_phone_number": "34960000000", "phone_number_id": "%s"},
                  "contacts": [{"profile": {"name": "Marta Ruiz"}, "wa_id": "%s"}],
                  "history": [{"metadata": {"phase": 0, "chunk_order": 1, "progress": 10},
                    "threads": [{"id": "%s", "messages": [
                      {"from": "%s", "id": "%s", "timestamp": "%d", "type": "text",
                       "text": {"body": "Hola, soy Marta Ruiz y quiero una cita para el tinte"},
                       "history_context": {"status": "READ"}}]}]}]}}]}]}
                """.formatted(PHONE_NUMBER_ID, customer, customer, customer, wamid, Instant.now().getEpochSecond());
    }

    /** Campo smb_app_state_sync como los de Meta: state_sync[] con el nombre y el teléfono de cada contacto. */
    private static String stateSync(String customer) {
        return """
                {"object": "whatsapp_business_account", "entry": [{"id": "100000000000999", "changes": [{
                  "field": "smb_app_state_sync", "value": {"messaging_product": "whatsapp",
                  "metadata": {"display_phone_number": "34960000000", "phone_number_id": "%s"},
                  "state_sync": [{"type": "contact", "contact": {"full_name": "Lucía Pérez", "first_name": "Lucía",
                    "phone_number": "%s"}, "action": "add", "metadata": {"timestamp": "%d"}}]}}]}]}
                """.formatted(PHONE_NUMBER_ID, customer, Instant.now().getEpochSecond());
    }

    /**
     * account_update como los de Meta (coexistencia). En los avisos de socio (PARTNER_...), la empresa de Pablo en
     * entry.id y la cuenta de WhatsApp del negocio en value.waba_info; en los demás, la cuenta en entry.id. En value, el
     * teléfono del negocio (phone_number), que no debe salir en ningún log, y el evento. extra: el resto del value.
     */
    private static String accountUpdate(String event, String extra) {
        if (event.startsWith("PARTNER_")) {
            return """
                    {"object": "whatsapp_business_account", "entry": [{"id": "1000000000000003", "changes": [{
                      "value": {"phone_number": "%s", "event": "%s", "waba_info": {"waba_id": "100000000000999",
                        "owner_business_id": "1000000000000004"}%s}, "field": "account_update"}]}]}
                    """.formatted(ACCOUNT_PHONE, event, extra);
        }
        return """
                {"object": "whatsapp_business_account", "entry": [{"id": "100000000000999", "changes": [{
                  "value": {"phone_number": "%s", "event": "%s"%s}, "field": "account_update"}]}]}
                """.formatted(ACCOUNT_PHONE, event, extra);
    }

    /** Aviso de estado como los de Meta, con recipient_id (el teléfono), que no debe salir en ningún log. */
    private static String statusUpdate(String recipient, String wamid, String status, String extra) {
        return """
                {"object": "whatsapp_business_account", "entry": [{"id": "100000000000999", "changes": [{
                  "field": "messages", "value": {"messaging_product": "whatsapp",
                  "metadata": {"display_phone_number": "34960000000", "phone_number_id": "%s"},
                  "statuses": [{"id": "%s", "status": "%s", "timestamp": "%d", "recipient_id": "%s",
                    "conversation": {"id": "c1", "origin": {"type": "service"}},
                    "pricing": {"billable": false, "pricing_model": "PMP", "category": "service",
                      "type": "free_customer_service"}%s}]}}]}]}
                """.formatted(PHONE_NUMBER_ID, wamid, status, Instant.now().getEpochSecond(), recipient, extra);
    }

    private static String sign(byte[] body) {
        return "sha256=" + HexFormat.of().formatHex(new WebhookSignatureVerifier(APP_SECRET).hmac(body));
    }

    /** Todo lo que acabaría en Cloud Logging: mensaje, excepciones con sus mensajes y su pila. */
    private static String render(ILoggingEvent event) {
        StringBuilder out = new StringBuilder(event.getFormattedMessage());
        for (IThrowableProxy t = event.getThrowableProxy(); t != null; t = t.getCause()) {
            out.append('\n').append(t.getClassName()).append(": ").append(t.getMessage());
            for (StackTraceElementProxy frame : t.getStackTraceElementProxyArray()) {
                out.append('\n').append(frame.getSTEAsString());
            }
        }
        return out.toString();
    }

    @TestConfiguration
    static class TestBeans {

        @Bean
        FakeAiProvider claude() {
            return new FakeAiProvider("claude-vertex");
        }

        @Bean
        FakeAiProvider gemini() {
            return new FakeAiProvider("gemini-vertex");
        }

        @Bean
        List<AiProvider> aiProviders(FakeAiProvider claude, FakeAiProvider gemini) {
            return List.of(claude, gemini);
        }

        /** Falla como RestClient ante un 400: con el cuerpo, teléfono y texto incluidos, en el mensaje. */
        @Bean
        WhatsAppSender whatsAppSender() {
            return (business, to, text) -> {
                if (to.phoneNumber().equals(SEND_FAILS)) {
                    throw new IllegalStateException("400 Bad Request: {\"to\":\"" + to.phoneNumber() + "\",\"body\":\"" + text + "\"}",
                            new RuntimeException("recipient " + to.phoneNumber()));
                }
                return Optional.empty();
            };
        }

        @Bean(destroyMethod = "close")
        ExecutorService attendExecutor() {
            return new SameThreadExecutorService();
        }
    }
}
