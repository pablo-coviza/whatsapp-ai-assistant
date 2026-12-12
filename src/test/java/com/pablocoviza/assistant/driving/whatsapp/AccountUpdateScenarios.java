package com.pablocoviza.assistant.driving.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pablocoviza.assistant.application.port.out.AccountDisconnectionRepository;
import com.pablocoviza.assistant.domain.model.AccountKind;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.DisconnectReason;
import com.pablocoviza.assistant.domain.model.Initiator;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * El asistente deja de contestar cuando Meta avisa de que el número del negocio se ha desconectado de la plataforma
 * (account_update, coexistencia), y vuelve cuando se reconecta, de punta a punta por el webhook firmado: con almacén en
 * memoria y con el emulador de Firestore (las dos subclases).
 */
abstract class AccountUpdateScenarios {

    static final String APP_SECRET = "secreto-de-prueba";
    /** La cuenta de WhatsApp del negocio de prueba (waba-id de application-test.yml) y su teléfono en el aviso. */
    static final String WABA = "100000000000999";
    static final String ACCOUNT_PHONE = "+34677777777";
    /** En los avisos de socio de Meta: la empresa de Pablo (entry.id) y la del negocio (waba_info.owner_business_id). */
    static final String PARTNER_BUSINESS = "1000000000000003";
    static final String OWNER_BUSINESS = "1000000000000004";
    /**
     * El ejemplo literal de PARTNER_REMOVED de la documentación de Meta («Onboard WhatsApp Business app users», leída
     * el 22/11/2026): entry.id es la empresa del socio y la cuenta del negocio va en value.waba_info.waba_id.
     */
    static final String META_PARTNER_REMOVED = """
            {"object":"whatsapp_business_account","entry":[{"id":"1000000000000003","time":1739212624,"changes":[{"value":{"event":"PARTNER_REMOVED","waba_info":{"waba_id":"100000000000999","owner_business_id":"1000000000000004"},"disconnection_info":{"reason":"PRIMARY_INACTIVITY","initiated_by":"SYSTEM"}},"field":"account_update"}]}]}""";
    static final BusinessId NORA = new BusinessId("estudio-nora");

    @Autowired
    private WhatsAppWebhookController controller;

    @Autowired
    protected List<String> sentMessages;

    @Autowired
    protected AccountDisconnectionRepository disconnections;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        sentMessages.clear();
        disconnections.clear(NORA);
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    /** El estado es compartido (el emulador, el contexto): nadie más se encuentra al negocio desconectado. */
    @AfterEach
    void tearDown() {
        disconnections.clear(NORA);
    }

    @Test
    void despuesDeQueElNegocioDesconectaLaAppElAsistenteNoContestaANadie() throws Exception {
        deliver(partnerRemoved()).andExpect(status().isOk());

        assertThat(disconnections.find(NORA)).hasValueSatisfying(disconnection -> {
            assertThat(disconnection.kind()).isEqualTo(AccountKind.PARTNER_REMOVED);
            assertThat(disconnection.reason()).isEqualTo(DisconnectReason.ACCOUNT_DISCONNECTED);
            assertThat(disconnection.initiatedBy()).isEqualTo(Initiator.USER);
        });
        deliver(message(newPhone(), "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());
        deliver(message(newPhone(), "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());
        assertThat(sentMessages).as("los mensajes se procesan pero no se contesta a ningún cliente").isEmpty();
    }

    /** Lo que falló el 22/11/2026: la cuenta del PARTNER_REMOVED de Meta no va en entry.id, va en waba_info. */
    @Test
    void elPartnerRemovedTalComoLoDocumentaMetaCallaAlAsistente() throws Exception {
        deliver(META_PARTNER_REMOVED).andExpect(status().isOk());

        assertThat(disconnections.find(NORA)).hasValueSatisfying(disconnection -> {
            assertThat(disconnection.kind()).isEqualTo(AccountKind.PARTNER_REMOVED);
            assertThat(disconnection.reason()).isEqualTo(DisconnectReason.PRIMARY_INACTIVITY);
            assertThat(disconnection.initiatedBy()).isEqualTo(Initiator.SYSTEM);
        });
        deliver(message(newPhone(), "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());
        assertThat(sentMessages).isEmpty();
    }

    /** entry.id de un aviso de socio es la empresa de Pablo: aunque coincida con la cuenta de un negocio, manda waba_info. */
    @Test
    void unPartnerRemovedDeOtraCuentaNoCallaAlNegocioAunqueEntryIdSeaSuCuenta() throws Exception {
        deliver(META_PARTNER_REMOVED.replace(WABA, "555555555555").replace(PARTNER_BUSINESS, WABA)).andExpect(status().isOk());

        assertThat(disconnections.find(NORA)).isEmpty();
        deliver(message(newPhone(), "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());
        assertThat(sentMessages).hasSize(1);
    }

    /**
     * Meta reintenta un PARTNER_REMOVED viejo (entry.time anterior) después de que el negocio se haya reconectado: el
     * número sigue conectado y el asistente sigue contestando.
     */
    @Test
    void unaDesconexionViejaReenviadaDespuesDeLaReconexionNoVuelveACallarAlAsistente() throws Exception {
        long now = Instant.now().getEpochSecond();
        deliver(accountUpdateAt("PARTNER_REMOVED", "", now - 120)).andExpect(status().isOk());
        deliver(accountUpdateAt("ACCOUNT_RECONNECTED", "", now - 60)).andExpect(status().isOk());

        deliver(accountUpdateAt("PARTNER_REMOVED", "", now - 120)).andExpect(status().isOk());

        assertThat(disconnections.find(NORA)).isEmpty();
        deliver(message(newPhone(), "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());
        assertThat(sentMessages).hasSize(1);
    }

    @Test
    void sinAvisoElAsistenteContestaComoSiempre() throws Exception {
        deliver(message(newPhone(), "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());

        assertThat(sentMessages).hasSize(1);
    }

    @Test
    void alReconectarseElAsistenteVuelveAContestar() throws Exception {
        deliver(partnerRemoved()).andExpect(status().isOk());
        String phone = newPhone();
        deliver(message(phone, "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());
        assertThat(sentMessages).isEmpty();

        deliver(accountUpdate("ACCOUNT_RECONNECTED", "")).andExpect(status().isOk());

        assertThat(disconnections.find(NORA)).isEmpty();
        deliver(message(phone, "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());
        assertThat(sentMessages).hasSize(1);
    }

    @Test
    void tambienCallaUnaBajaDelNumeroYUnAvisoRepetidoNoCambiaNada() throws Exception {
        String offboarded = accountUpdate("ACCOUNT_OFFBOARDED", "");

        deliver(offboarded).andExpect(status().isOk());
        deliver(offboarded).andExpect(status().isOk());

        assertThat(disconnections.find(NORA)).hasValueSatisfying(
                disconnection -> assertThat(disconnection.kind()).isEqualTo(AccountKind.ACCOUNT_OFFBOARDED));
        deliver(message(newPhone(), "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());
        assertThat(sentMessages).isEmpty();
    }

    @Test
    void unAvisoDeOtraCuentaOUnEventoQueNoCambiaNadaNoCallaAlAsistente() throws Exception {
        deliver(partnerRemoved().replace(WABA, "555555555555")).andExpect(status().isOk());
        deliver(accountUpdate("ACCOUNT_VIOLATION", ", \"violation_info\": {\"type\": \"SPAM\"}")).andExpect(status().isOk());
        deliver(accountUpdate("EVENTO_QUE_META_AÑADA_MAÑANA", "")).andExpect(status().isOk());

        deliver(message(newPhone(), "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());

        assertThat(disconnections.find(NORA)).isEmpty();
        assertThat(sentMessages).hasSize(1);
    }

    /** Un aviso sin firma o con firma falsa no calla a nadie. */
    @Test
    void unAvisoSinFirmaOConFirmaFalsaDevuelve401YNoCallaAlAsistente() throws Exception {
        byte[] body = partnerRemoved().getBytes(StandardCharsets.UTF_8);

        mvc.perform(post("/webhook/whatsapp").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/webhook/whatsapp").contentType(MediaType.APPLICATION_JSON).content(body)
                        .header("X-Hub-Signature-256", "sha256=" + "00".repeat(32)))
                .andExpect(status().isUnauthorized());

        assertThat(disconnections.find(NORA)).isEmpty();
        deliver(message(newPhone(), "wamid.CLI." + UUID.randomUUID(), Instant.now())).andExpect(status().isOk());
        assertThat(sentMessages).hasSize(1);
    }

    /** El aviso va antes que los mensajes del mismo lote: el mensaje que viaja con él ya no se contesta. */
    @Test
    void unMensajeDelMismoLoteQueElAvisoDeDesconexionNoSeContesta() throws Exception {
        String batch = """
                {"object": "whatsapp_business_account", "entry": [
                 {"id": "%s", "changes": [{"value": {"event": "PARTNER_REMOVED", "waba_info": {"waba_id": "%s",
                   "owner_business_id": "%s"}}, "field": "account_update"}]},
                 {"id": "%s", "changes": [{"field": "messages", "value": {"messaging_product": "whatsapp",
                   "metadata": {"display_phone_number": "34960000000", "phone_number_id": "1234567890"},
                   "messages": [{"from": "%s", "id": "wamid.CLI.%s", "timestamp": "%d", "type": "text",
                                 "text": {"body": "¿Cuánto cuesta una limpieza facial?"}}]}}]}]}
                """.formatted(PARTNER_BUSINESS, WABA, OWNER_BUSINESS, WABA, newPhone(), UUID.randomUUID(),
                        Instant.now().getEpochSecond());

        deliver(batch).andExpect(status().isOk());

        assertThat(disconnections.find(NORA)).isPresent();
        assertThat(sentMessages).isEmpty();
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

    /** Lo que pasó el 22/11/2026: el negocio quita al asistente desde Ajustes > Cuenta > Plataforma para empresas. */
    protected static String partnerRemoved() {
        return accountUpdate("PARTNER_REMOVED", ", \"disconnection_info\": {\"reason\": \"ACCOUNT_DISCONNECTED\","
                + " \"initiated_by\": \"USER\"}");
    }

    /** extra: el resto del value (empieza por coma), como disconnection_info. */
    protected static String accountUpdate(String event, String extra) {
        return accountUpdate(event, extra, "");
    }

    /** Un account_update con entry.time (segundos Unix), como lo manda Meta. */
    protected static String accountUpdateAt(String event, String extra, long time) {
        return accountUpdate(event, extra, "\"time\":" + time + ",");
    }

    /**
     * Con la forma de Meta para cada event: los de socio (PARTNER_...), con la empresa de Pablo en entry.id y la cuenta
     * del negocio en waba_info; los demás, con la cuenta en entry.id y el teléfono del negocio en value.
     */
    private static String accountUpdate(String event, String extra, String time) {
        if (event.startsWith("PARTNER_")) {
            return """
                    {"object":"whatsapp_business_account","entry":[{"id":"%s",%s"changes":[{"value":{"event":"%s","waba_info":{"waba_id":"%s","owner_business_id":"%s"}%s},"field":"account_update"}]}]}
                    """.formatted(PARTNER_BUSINESS, time, event, WABA, OWNER_BUSINESS, extra);
        }
        return """
                {"object":"whatsapp_business_account","entry":[{"id":"%s",%s"changes":[{"value":{"phone_number":"%s","event":"%s"%s},"field":"account_update"}]}]}
                """.formatted(WABA, time, ACCOUNT_PHONE, event, extra);
    }

    protected static String message(String from, String wamid, Instant sentAt) {
        return """
                {"object": "whatsapp_business_account", "entry": [{"id": "%s", "changes": [{
                  "field": "messages", "value": {"messaging_product": "whatsapp",
                  "metadata": {"display_phone_number": "34960000000", "phone_number_id": "1234567890"},
                  "contacts": [{"profile": {"name": "Lucía"}, "wa_id": "%s"}],
                  "messages": [{"from": "%s", "id": "%s", "timestamp": "%d", "type": "text",
                                "text": {"body": "¿Cuánto cuesta una limpieza facial?"}}]}}]}]}
                """.formatted(WABA, from, from, wamid, sentAt.getEpochSecond());
    }

    private static String sign(byte[] body) {
        return "sha256=" + HexFormat.of().formatHex(new WebhookSignatureVerifier(APP_SECRET).hmac(body));
    }
}
