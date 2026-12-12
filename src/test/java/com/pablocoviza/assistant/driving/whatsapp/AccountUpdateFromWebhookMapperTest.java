package com.pablocoviza.assistant.driving.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.pablocoviza.assistant.domain.model.AccountIdSource;
import com.pablocoviza.assistant.domain.model.AccountKind;
import com.pablocoviza.assistant.domain.model.AccountUpdate;
import com.pablocoviza.assistant.domain.model.DisconnectReason;
import com.pablocoviza.assistant.domain.model.Initiator;
import com.pablocoviza.assistant.driving.whatsapp.dto.WebhookPayload;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * El webhook account_update de la documentación de Meta (coexistencia, «Onboard WhatsApp Business app users»): en
 * value, el event y, si es PARTNER_REMOVED, disconnection_info con el motivo y quién la inició. La cuenta de WhatsApp
 * del negocio va en value.waba_info.waba_id en los avisos de socio (PARTNER_REMOVED: ahí entry.id es la empresa del
 * socio) y en entry.id en ACCOUNT_OFFBOARDED y ACCOUNT_RECONNECTED. value.phone_number es un teléfono y no se lee.
 */
class AccountUpdateFromWebhookMapperTest {

    private static final String WABA = "100000000000999";

    private final AccountUpdateFromWebhookMapper mapper = new AccountUpdateFromWebhookMapper();

    @Test
    void partnerRemovedTraeElMotivoYQuienLoHizo() {
        WebhookPayload payload = read("""
                {"object":"whatsapp_business_account","entry":[{"id":"100000000000999","changes":[{"value":{"phone_number":"+34677777777","event":"PARTNER_REMOVED","disconnection_info":{"reason":"ACCOUNT_DISCONNECTED","initiated_by":"USER"}},"field":"account_update"}]}]}""");

        assertThat(mapper.accountUpdatesFrom(payload)).containsExactly(
                new AccountUpdate(WABA, AccountKind.PARTNER_REMOVED, DisconnectReason.ACCOUNT_DISCONNECTED, Initiator.USER));
    }

    /**
     * El ejemplo literal de la documentación de Meta («Onboard WhatsApp Business app users», leída el 22/11/2026): en
     * PARTNER_REMOVED entry.id es la empresa del socio (la de Pablo) y la cuenta del negocio va en value.waba_info.
     */
    @Test
    void enElPartnerRemovedDeMetaLaCuentaEsLaDeWabaInfoYNoLaDeEntryId() {
        WebhookPayload payload = read("""
                {"object":"whatsapp_business_account","entry":[{"id":"1000000000000003","time":1739212624,"changes":[{"value":{"event":"PARTNER_REMOVED","waba_info":{"waba_id":"100000000000999","owner_business_id":"1000000000000004"},"disconnection_info":{"reason":"PRIMARY_INACTIVITY","initiated_by":"SYSTEM"}},"field":"account_update"}]}]}""");

        assertThat(mapper.accountUpdatesFrom(payload))
                .extracting(AccountUpdate::wabaId, AccountUpdate::kind, AccountUpdate::reason, AccountUpdate::initiatedBy,
                        AccountUpdate::at)
                .containsExactly(tuple("100000000000999", AccountKind.PARTNER_REMOVED, DisconnectReason.PRIMARY_INACTIVITY,
                        Initiator.SYSTEM, Instant.ofEpochSecond(1739212624L)));
        assertThat(mapper.accountUpdatesFrom(payload)).singleElement().satisfies(update -> {
            assertThat(update.source()).isEqualTo(AccountIdSource.WABA_INFO);
            assertThat(update.event()).isEqualTo("PARTNER_REMOVED");
        });
    }

    /** Como los manda Meta: entry.id es la cuenta de WhatsApp del negocio, con entry.time y sin waba_info. */
    @Test
    void enAccountOffboardedYAccountReconnectedLaCuentaEsLaDeEntryId() {
        for (AccountKind kind : new AccountKind[] {AccountKind.ACCOUNT_OFFBOARDED, AccountKind.ACCOUNT_RECONNECTED}) {
            WebhookPayload payload = read("""
                    {"entry":[{"id":"100000000000999","time":1739212624,"changes":[{"value":{"phone_number":"+34677777777","event":"%s"},"field":"account_update"}]}],"object":"whatsapp_business_account"}"""
                    .formatted(kind));

            assertThat(mapper.accountUpdatesFrom(payload)).as(kind.name()).containsExactly(new AccountUpdate(WABA, kind, null,
                    null, Instant.ofEpochSecond(1739212624L), AccountIdSource.ENTRY, kind.name()));
        }
    }

    /** Un waba_info sin cuenta no vale: se sigue con entry.id, como antes. */
    @Test
    void unWabaInfoSinCuentaDejaLaDeEntryId() {
        for (String wabaInfo : new String[] {"null", "{}", "{\"waba_id\":null}", "{\"waba_id\":\"  \"}",
                "{\"owner_business_id\":\"1000000000000004\"}"}) {
            assertThat(mapper.accountUpdatesFrom(account("{\"event\":\"PARTNER_REMOVED\",\"waba_info\":" + wabaInfo + "}")))
                    .as(wabaInfo).containsExactly(new AccountUpdate(WABA, AccountKind.PARTNER_REMOVED, null, null));
        }
    }

    /** Con la cuenta en waba_info, que falte entry.id no descarta el aviso. */
    @Test
    void conLaCuentaEnWabaInfoNoHaceFaltaEntryId() {
        WebhookPayload payload = read("""
                {"object":"whatsapp_business_account","entry":[{"changes":[{"value":{"event":"PARTNER_REMOVED","waba_info":{"waba_id":" 100000000000999 "}},"field":"account_update"}]}]}""");

        assertThat(mapper.accountUpdatesFrom(payload)).containsExactly(new AccountUpdate(WABA, AccountKind.PARTNER_REMOVED,
                null, null, null, AccountIdSource.WABA_INFO, "PARTNER_REMOVED"));
    }

    /** Otro aviso de socio (el del alta): no cambia nada, pero su cuenta también es la de waba_info y su nombre se guarda. */
    @Test
    void unAvisoDeSocioQueNoSeConoceEsOtroConLaCuentaDeWabaInfoYSuNombre() {
        WebhookPayload payload = read("""
                {"object":"whatsapp_business_account","entry":[{"id":"1000000000000003","time":1739212624,"changes":[{"value":{"event":"PARTNER_ADDED","waba_info":{"waba_id":"100000000000999","owner_business_id":"1000000000000004"}},"field":"account_update"}]}]}""");

        assertThat(mapper.accountUpdatesFrom(payload)).containsExactly(new AccountUpdate(WABA, AccountKind.OTRO, null, null,
                Instant.ofEpochSecond(1739212624L), AccountIdSource.WABA_INFO, "PARTNER_ADDED"));
    }

    /** El nombre del event va al log: como mucho 40 caracteres y solo [A-Z_], venga lo que venga. */
    @Test
    void elNombreDelEventSeRecortaA40CaracteresYSoloConMayusculasYGuionBajo() {
        assertThat(event("partner_app_installed")).isEqualTo("PARTNER_APP_INSTALLED");
        assertThat(event(" ACCOUNT_VIOLATION ")).isEqualTo("ACCOUNT_VIOLATION");
        assertThat(event("EVENTO +34677777777 <b>hola</b>\\n{}")).isEqualTo("EVENTOBHOLABN");
        assertThat(event("A".repeat(39) + "_BCDEF")).isEqualTo("A".repeat(39) + "_");
        assertThat(event("34677777777")).as("sin ninguna letra").isNull();
        assertThat(event("")).isNull();
        assertThat(mapper.accountUpdatesFrom(account("{\"phone_number\":\"+34677777777\"}")).getFirst().event())
                .as("sin event").isNull();
    }

    /** El event que el asistente no conoce deja su nombre en el log; los que conoce, nada. Nunca el teléfono ni la cuenta. */
    @Test
    void elEventQueNoSeConoceDejaSuNombreEnElLog() {
        List<String> logs = logsOf(() -> {
            mapper.accountUpdatesFrom(account("{\"phone_number\":\"+34677777777\",\"event\":\"PARTNER_APP_INSTALLED\"}"));
            mapper.accountUpdatesFrom(account("{\"phone_number\":\"+34677777777\",\"event\":\"PARTNER_REMOVED\"}"));
            mapper.accountUpdatesFrom(account("{\"phone_number\":\"+34677777777\",\"event\":\"ACCOUNT_RECONNECTED\"}"));
            mapper.accountUpdatesFrom(account("{\"phone_number\":\"+34677777777\"}"));
        });

        assertThat(logs).containsExactly("account_update con un event que el asistente no conoce: event=PARTNER_APP_INSTALLED",
                "account_update con un event que el asistente no conoce: event=-");
        assertThat(String.join("\n", logs)).doesNotContain("677777777", WABA).doesNotContainPattern("\\d{9,}");
    }

    @Test
    void accountOffboardedYAccountReconnectedNoTraenMotivo() {
        assertThat(mapper.accountUpdatesFrom(account("{\"event\":\"ACCOUNT_OFFBOARDED\"}")))
                .containsExactly(new AccountUpdate(WABA, AccountKind.ACCOUNT_OFFBOARDED, null, null));
        assertThat(mapper.accountUpdatesFrom(account("{\"event\":\"ACCOUNT_RECONNECTED\",\"phone_number\":\"+34677777777\"}")))
                .containsExactly(new AccountUpdate(WABA, AccountKind.ACCOUNT_RECONNECTED, null, null));
    }

    @Test
    void cadaMotivoYCadaIniciadorSeLeen() {
        for (DisconnectReason reason : DisconnectReason.values()) {
            if (reason == DisconnectReason.OTRO) {
                continue;
            }
            for (Initiator initiator : Initiator.values()) {
                assertThat(mapper.accountUpdatesFrom(account("{\"event\":\"PARTNER_REMOVED\",\"disconnection_info\":"
                        + "{\"reason\":\"%s\",\"initiated_by\":\"%s\"}}".formatted(reason, initiator))))
                        .containsExactly(new AccountUpdate(WABA, AccountKind.PARTNER_REMOVED, reason, initiator));
            }
        }
    }

    @Test
    void unEventoQueNoSeConoceEsOtro() {
        assertThat(mapper.accountUpdatesFrom(account("{\"event\":\"ACCOUNT_VIOLATION\"}")))
                .containsExactly(new AccountUpdate(WABA, AccountKind.OTRO, null, null, null, AccountIdSource.ENTRY,
                        "ACCOUNT_VIOLATION"));
        assertThat(mapper.accountUpdatesFrom(account("{\"event\":\"\"}")))
                .containsExactly(new AccountUpdate(WABA, AccountKind.OTRO, null, null));
        assertThat(mapper.accountUpdatesFrom(account("{\"phone_number\":\"+34677777777\"}")))
                .as("sin event").containsExactly(new AccountUpdate(WABA, AccountKind.OTRO, null, null));
    }

    @Test
    void unMotivoNuevoEsOtroYUnIniciadorNuevoEsNull() {
        assertThat(mapper.accountUpdatesFrom(account("{\"event\":\"PARTNER_REMOVED\",\"disconnection_info\":"
                + "{\"reason\":\"MOTIVO_NUEVO\",\"initiated_by\":\"ALGUIEN\"}}")))
                .containsExactly(new AccountUpdate(WABA, AccountKind.PARTNER_REMOVED, DisconnectReason.OTRO, null));
        assertThat(mapper.accountUpdatesFrom(account("{\"event\":\"PARTNER_REMOVED\",\"disconnection_info\":{}}")))
                .containsExactly(new AccountUpdate(WABA, AccountKind.PARTNER_REMOVED, null, null));
    }

    @Test
    void laHoraDelAvisoEsLaDeEntryTimeEnSegundos() {
        WebhookPayload payload = read("""
                {"object":"whatsapp_business_account","entry":[{"id":"100000000000999","time":1761729302,"changes":[{"value":{"event":"PARTNER_REMOVED"},"field":"account_update"}]}]}""");

        assertThat(mapper.accountUpdatesFrom(payload)).containsExactly(new AccountUpdate(WABA, AccountKind.PARTNER_REMOVED,
                null, null, Instant.ofEpochSecond(1761729302L)));
    }

    @Test
    void unaHoraQueNoEsCreibleOQueFaltaDejaElAvisoSinHora() {
        for (String time : new String[] {",\"time\":0", ",\"time\":-5", ",\"time\":99999999999999", ""}) {
            WebhookPayload payload = read("""
                    {"object":"whatsapp_business_account","entry":[{"id":"100000000000999"%s,"changes":[{"value":{"event":"PARTNER_REMOVED"},"field":"account_update"}]}]}"""
                    .formatted(time));

            assertThat(mapper.accountUpdatesFrom(payload)).as(time).singleElement()
                    .satisfies(update -> assertThat(update.at()).isNull());
        }
    }

    @Test
    void sinElIdDeLaCuentaSeDescarta() {
        WebhookPayload payload = read("""
                {"object":"whatsapp_business_account","entry":[
                  {"changes":[{"value":{"event":"PARTNER_REMOVED"},"field":"account_update"}]},
                  {"id":"","changes":[{"value":{"event":"PARTNER_REMOVED"},"field":"account_update"}]},
                  {"id":"100000000000999","changes":[{"value":{"event":"ACCOUNT_RECONNECTED"},"field":"account_update"}]}]}""");

        assertThat(mapper.accountUpdatesFrom(payload))
                .containsExactly(new AccountUpdate(WABA, AccountKind.ACCOUNT_RECONNECTED, null, null));
    }

    @Test
    void variosAvisosDeVariasCuentasSeLeenEnOrden() {
        WebhookPayload payload = read("""
                {"object":"whatsapp_business_account","entry":[
                  {"id":"111111","changes":[{"value":{"event":"PARTNER_REMOVED"},"field":"account_update"},
                                            {"value":{"event":"ACCOUNT_RECONNECTED"},"field":"account_update"}]},
                  {"id":"222222","changes":[{"value":{"event":"ACCOUNT_OFFBOARDED"},"field":"account_update"}]}]}""");

        assertThat(mapper.accountUpdatesFrom(payload)).extracting(AccountUpdate::wabaId, AccountUpdate::kind).containsExactly(
                tuple("111111", AccountKind.PARTNER_REMOVED),
                tuple("111111", AccountKind.ACCOUNT_RECONNECTED),
                tuple("222222", AccountKind.ACCOUNT_OFFBOARDED));
    }

    /** Solo cuenta el campo account_update: el mismo value en otro campo (o history, o la sincronización) no es un aviso. */
    @Test
    void soloElCampoAccountUpdateCuenta() {
        String value = "{\"event\":\"PARTNER_REMOVED\",\"disconnection_info\":{\"reason\":\"ACCOUNT_DISCONNECTED\","
                + "\"initiated_by\":\"USER\"}}";
        for (String field : new String[] {"messages", "smb_message_echoes", "history", "smb_app_state_sync", "otro_campo"}) {
            assertThat(mapper.accountUpdatesFrom(read(payload(field, value)))).as(field).isEmpty();
        }
    }

    /** history con la forma real (history[].threads[].messages[] con nombres y texto) y la sincronización de contactos. */
    @Test
    void historyYSmbAppStateSyncNoSonAvisosDeCuenta() {
        WebhookPayload history = read("""
                {"object":"whatsapp_business_account","entry":[{"id":"100000000000999","changes":[{"field":"history","value":{
                  "messaging_product":"whatsapp","metadata":{"display_phone_number":"34960000000","phone_number_id":"1234567890"},
                  "history":[{"metadata":{"phase":0,"chunk_order":1,"progress":10},"threads":[{"id":"34600000001","messages":[
                    {"from":"34600000001","id":"wamid.H1","timestamp":"1760868000","type":"text","text":{"body":"Hola, soy Marta Ruiz"},
                     "history_context":{"status":"READ"}}]}]}]}}]}]}""");
        WebhookPayload sync = read("""
                {"object":"whatsapp_business_account","entry":[{"id":"100000000000999","changes":[{"field":"smb_app_state_sync","value":{
                  "messaging_product":"whatsapp","metadata":{"display_phone_number":"34960000000","phone_number_id":"1234567890"},
                  "state_sync":[{"type":"contact","contact":{"full_name":"Lucía Pérez","first_name":"Lucía","phone_number":"34600000002"},
                    "action":"add","metadata":{"timestamp":"1760868000"}}]}}]}]}""");

        assertThat(mapper.accountUpdatesFrom(history)).isEmpty();
        assertThat(mapper.accountUpdatesFrom(sync)).isEmpty();
    }

    @Test
    void unMensajeNormalNoEsUnAvisoDeCuenta() {
        WebhookPayload payload = read("""
                {"object":"whatsapp_business_account","entry":[{"id":"100000000000999","changes":[{"field":"messages","value":{
                  "messaging_product":"whatsapp","metadata":{"phone_number_id":"1234567890"},
                  "messages":[{"from":"34600000001","id":"wamid.M1","timestamp":"1760868000","type":"text","text":{"body":"hola"}}]}}]}]}""");

        assertThat(mapper.accountUpdatesFrom(payload)).isEmpty();
    }

    /** El teléfono del aviso (value.phone_number) no se lee: ni el DTO ni el aviso tienen dónde ponerlo. */
    @Test
    void elAvisoNoTieneNingunCampoParaElTelefono() {
        assertThat(Arrays.stream(AccountUpdate.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("wabaId", "kind", "reason", "initiatedBy", "at", "source", "event");
        assertThat(Arrays.stream(WebhookPayload.Value.class.getRecordComponents()).map(RecordComponent::getName))
                .noneMatch(name -> name.toLowerCase().contains("phone_number") || name.toLowerCase().contains("phonenumber"));
        AccountUpdate update = mapper.accountUpdatesFrom(account("{\"event\":\"PARTNER_REMOVED\",\"phone_number\":\"+34677777777\","
                + "\"disconnection_info\":{\"reason\":\"ACCOUNT_DISCONNECTED\",\"initiated_by\":\"USER\"}}")).getFirst();
        assertThat(update.toString()).doesNotContain("677777777").doesNotContain("+34");
    }

    @Test
    void conUnPayloadVacioNoHayAvisos() {
        assertThat(mapper.accountUpdatesFrom(null)).isEmpty();
        assertThat(mapper.accountUpdatesFrom(new WebhookPayload("whatsapp_business_account", null))).isEmpty();
        assertThat(mapper.accountUpdatesFrom(read("{\"object\":\"whatsapp_business_account\",\"entry\":[{\"id\":\"1\"}]}")))
                .isEmpty();
        assertThat(mapper.accountUpdatesFrom(read("{\"object\":\"whatsapp_business_account\",\"entry\":[{\"id\":\"1\","
                + "\"changes\":[{\"field\":\"account_update\"}]}]}"))).isEmpty();
    }

    private static WebhookPayload account(String value) {
        return read(payload("account_update", value));
    }

    /** El event que guarda el aviso cuando Meta manda ese nombre. */
    private String event(String name) {
        String json = JsonMapper.builder().build().writeValueAsString(java.util.Map.of("event", name));
        return mapper.accountUpdatesFrom(account(json)).getFirst().event();
    }

    private static List<String> logsOf(Runnable action) {
        Logger logger = (Logger) LoggerFactory.getLogger(AccountUpdateFromWebhookMapper.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            action.run();
        } finally {
            logger.detachAppender(appender);
        }
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private static String payload(String field, String value) {
        return "{\"object\":\"whatsapp_business_account\",\"entry\":[{\"id\":\"" + WABA + "\",\"changes\":[{\"value\":" + value
                + ",\"field\":\"" + field + "\"}]}]}";
    }

    private static WebhookPayload read(String json) {
        return JsonMapper.builder().build().readValue(json, WebhookPayload.class);
    }
}
