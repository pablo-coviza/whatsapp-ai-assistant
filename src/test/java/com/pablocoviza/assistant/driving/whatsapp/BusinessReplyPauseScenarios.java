package com.pablocoviza.assistant.driving.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * El asistente se aparta de un chat cuando el negocio contesta a mano (coexistencia), de punta a punta por el
 * webhook firmado: con almacén en memoria y con el emulador de Firestore (las dos subclases).
 */
abstract class BusinessReplyPauseScenarios {

    static final String APP_SECRET = "secreto-de-prueba";

    @Autowired
    private WhatsAppWebhookController controller;

    @Autowired
    protected List<String> sentMessages;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        sentMessages.clear();
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test
    void despuesDeUnEcoDelNegocioElAsistenteNoContestaAEseClienteYSiAOtro() throws Exception {
        String phone = newPhone();
        deliver(echo(phone, "wamid.ECO." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());

        deliver(message(phone, "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());
        assertThat(sentMessages).as("el mensaje se procesa pero no se contesta").isEmpty();

        deliver(message(newPhone(), "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());
        assertThat(sentMessages).as("otro cliente sí recibe respuesta").hasSize(1);
    }

    @Test
    void sinEcoElAsistenteContestaComoSiempre() throws Exception {
        deliver(message(newPhone(), "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());

        assertThat(sentMessages).hasSize(1);
    }

    @Test
    void unEcoConElTelefonoConMasTambienPausa() throws Exception {
        String phone = newPhone();
        deliver(echo("+" + phone, "wamid.ECO." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());

        deliver(message(phone, "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());

        assertThat(sentMessages).isEmpty();
    }

    @Test
    void unEcoSinFirmaOConFirmaFalsaDevuelve401YNoPausa() throws Exception {
        String phone = newPhone();
        byte[] body = echo(phone, "wamid.ECO." + UUID.randomUUID(), Instant.now()).getBytes(StandardCharsets.UTF_8);

        mvc.perform(post("/webhook/whatsapp").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/webhook/whatsapp").contentType(MediaType.APPLICATION_JSON).content(body)
                        .header("X-Hub-Signature-256", "sha256=" + "00".repeat(32)))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/webhook/whatsapp").contentType(MediaType.APPLICATION_JSON).content(body)
                        .header("X-Hub-Signature-256", sign("otro cuerpo".getBytes(StandardCharsets.UTF_8))))
                .andExpect(status().isUnauthorized());

        deliver(message(phone, "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());
        assertThat(sentMessages).as("sin pausa, el asistente contesta").hasSize(1);
    }

    /** Lo que envía la API no vuelve como eco: solo avisos de estado (campo messages), que no pausan. */
    @Test
    void laRespuestaDelPropioAsistenteNoPausaNiPorSuAvisoDeEstadoNiPorSuEco() throws Exception {
        String phone = newPhone();
        deliver(message(phone, "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());
        assertThat(sentMessages).hasSize(1);
        String outgoing = WebhookTestSender.lastOutgoingWamid();

        deliver(statusUpdate(phone, outgoing, "sent")).andExpect(status().isOk());
        deliver(statusUpdate(phone, outgoing, "delivered")).andExpect(status().isOk());
        deliver(message(phone, "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());
        assertThat(sentMessages).as("el aviso de estado de lo que mandó el asistente no pausa").hasSize(2);

        // Defensa adicional: aunque Meta devolviera como eco un mensaje del asistente, su wamid está registrado.
        deliver(echo(phone, outgoing, Instant.now())).andExpect(status().isOk());
        deliver(message(phone, "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());
        assertThat(sentMessages).hasSize(3);
    }

    @Test
    void historyYSmbAppStateSyncNoPausan() throws Exception {
        String phone = newPhone();
        deliver(history(phone, "wamid.HIST." + UUID.randomUUID())).andExpect(status().isOk());
        deliver(stateSync(phone)).andExpect(status().isOk());

        deliver(message(phone, "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());

        assertThat(sentMessages).hasSize(1);
    }

    /** El mismo eco reenviado por Meta no cambia nada. */
    @Test
    void unEcoReenviadoSigueSiendoLaMismaPausa() throws Exception {
        String phone = newPhone();
        String body = echo(phone, "wamid.ECO." + UUID.randomUUID(), Instant.now());

        deliver(body).andExpect(status().isOk());
        deliver(body).andExpect(status().isOk());
        deliver(message(phone, "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());

        assertThat(sentMessages).isEmpty();
    }

    /** La prueba de staging (infra/scripts/eco-prueba-staging.sh): un eco de hace 11 h 50 min pausa los 10 minutos que quedan. */
    @Test
    void unEcoDeHaceOnceHorasYCincuentaMinutosPausaLoQueQueda() throws Exception {
        String phone = newPhone();
        deliver(echo(phone, "wamid.ECO." + UUID.randomUUID(), Instant.now().minus(Duration.ofHours(11).plusMinutes(50))))
                .andExpect(status().isOk());

        deliver(message(phone, "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());

        assertThat(sentMessages).isEmpty();
    }

    @Test
    void unEcoDeHaceMasDeDoceHorasYaNoPausa() throws Exception {
        String phone = newPhone();
        deliver(echo(phone, "wamid.ECO." + UUID.randomUUID(), Instant.now().minus(Duration.ofHours(12).plusMinutes(10))))
                .andExpect(status().isOk());

        deliver(message(phone, "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());

        assertThat(sentMessages).hasSize(1);
    }

    protected ResultActions deliver(String json) throws Exception {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        return mvc.perform(post("/webhook/whatsapp")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .header("X-Hub-Signature-256", sign(body)));
    }

    protected static String newPhone() {
        return "3469" + (1_000_000 + new Random().nextInt(9_000_000));
    }

    private static String sign(byte[] body) {
        return "sha256=" + HexFormat.of().formatHex(new WebhookSignatureVerifier(APP_SECRET).hmac(body));
    }

    protected static String message(String from, String wamid, Instant sentAt) {
        return """
                {"object": "whatsapp_business_account", "entry": [{"id": "100000000000999", "changes": [{
                  "field": "messages", "value": {"messaging_product": "whatsapp",
                  "metadata": {"display_phone_number": "34960000000", "phone_number_id": "1234567890"},
                  "contacts": [{"profile": {"name": "Lucía"}, "wa_id": "%s"}],
                  "messages": [{"from": "%s", "id": "%s", "timestamp": "%d", "type": "text",
                                "text": {"body": "¿Cuánto cuesta una limpieza facial?"}}]}}]}]}
                """.formatted(from, from, wamid, sentAt.getEpochSecond());
    }

    protected static String echo(String to, String wamid, Instant sentAt) {
        return field("smb_message_echoes", to, wamid, sentAt);
    }

    private static String field(String field, String to, String wamid, Instant sentAt) {
        return """
                {"object": "whatsapp_business_account", "entry": [{"id": "100000000000999", "changes": [{
                  "field": "%s", "value": {"messaging_product": "whatsapp",
                  "metadata": {"display_phone_number": "34960000000", "phone_number_id": "1234567890"},
                  "message_echoes": [{"from": "34960000000", "to": "%s", "id": "%s", "timestamp": "%d", "type": "text",
                                      "text": {"body": "¡Claro! Te esperamos a las 5."}}]}}]}]}
                """.formatted(field, to, wamid, sentAt.getEpochSecond());
    }

    /**
     * Campo history como lo documenta Meta (coexistencia): history[].threads[].messages[], con metadata de fase y
     * progreso. El mensaje lleva from (el cliente), un nombre y el texto, que el asistente no lee.
     */
    protected static String history(String customer, String wamid) {
        return """
                {"object": "whatsapp_business_account", "entry": [{"id": "100000000000999", "changes": [{
                  "field": "history", "value": {"messaging_product": "whatsapp",
                  "metadata": {"display_phone_number": "34960000000", "phone_number_id": "1234567890"},
                  "history": [{"metadata": {"phase": 0, "chunk_order": 1, "progress": 10},
                    "threads": [{"id": "%s", "messages": [
                      {"from": "%s", "id": "%s", "timestamp": "%d", "type": "text",
                       "text": {"body": "Hola, soy Marta Ruiz"}, "history_context": {"status": "READ"}}]}]}]}}]}]}
                """.formatted(customer, customer, wamid, Instant.now().getEpochSecond());
    }

    /** Campo smb_app_state_sync como lo documenta Meta: state_sync[] de contactos, con nombre y teléfono. */
    protected static String stateSync(String customer) {
        return """
                {"object": "whatsapp_business_account", "entry": [{"id": "100000000000999", "changes": [{
                  "field": "smb_app_state_sync", "value": {"messaging_product": "whatsapp",
                  "metadata": {"display_phone_number": "34960000000", "phone_number_id": "1234567890"},
                  "state_sync": [{"type": "contact", "contact": {"full_name": "Lucía Pérez", "first_name": "Lucía",
                    "phone_number": "%s"}, "action": "add", "metadata": {"timestamp": "%d"}}]}}]}]}
                """.formatted(customer, Instant.now().getEpochSecond());
    }

    private static String statusUpdate(String recipient, String wamid, String status) {
        return """
                {"object": "whatsapp_business_account", "entry": [{"id": "100000000000999", "changes": [{
                  "field": "messages", "value": {"messaging_product": "whatsapp",
                  "metadata": {"display_phone_number": "34960000000", "phone_number_id": "1234567890"},
                  "statuses": [{"id": "%s", "status": "%s", "timestamp": "%d", "recipient_id": "%s"}]}}]}]}
                """.formatted(wamid, status, Instant.now().getEpochSecond(), recipient);
    }
}
