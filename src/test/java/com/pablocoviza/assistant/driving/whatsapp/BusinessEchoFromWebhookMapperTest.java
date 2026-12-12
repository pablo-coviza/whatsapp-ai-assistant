package com.pablocoviza.assistant.driving.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.domain.model.BusinessEcho;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.driving.whatsapp.dto.WebhookPayload;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * El webhook smb_message_echoes de la documentación de Meta (coexistencia): value.message_echoes, con
 * from (el negocio), to (el cliente), id, timestamp y type; el contenido va en una clave con el nombre del tipo.
 */
class BusinessEchoFromWebhookMapperTest {

    private final BusinessEchoFromWebhookMapper mapper = new BusinessEchoFromWebhookMapper();

    @Test
    void leeElEcoConElClienteElIdYLaHora() {
        WebhookPayload payload = read(echoPayload("smb_message_echoes", """
                {"from": "34960000000", "to": "34600000001", "id": "wamid.ECO1", "timestamp": "1760868000",
                 "type": "text", "text": {"body": "¡Claro! Te esperamos a las 5."}}"""));

        assertThat(mapper.businessEchoesFrom(payload)).containsExactly(
                new BusinessEcho("wamid.ECO1", "1234567890", new ContactId("34600000001"), Instant.ofEpochSecond(1760868000)));
    }

    @Test
    void quitaElMasDelTelefonoParaQueCoincidaConElDelMensajeEntrante() {
        WebhookPayload payload = read(echoPayload("smb_message_echoes",
                "{\"to\": \"+34600000001\", \"id\": \"wamid.ECO1\", \"timestamp\": \"1760868000\", \"type\": \"text\"}"));

        assertThat(mapper.businessEchoesFrom(payload)).singleElement()
                .extracting(BusinessEcho::contact).isEqualTo(new ContactId("34600000001"));
    }

    @Test
    void admiteElTimestampComoNumeroOComoTexto() {
        WebhookPayload payload = read(echoPayload("smb_message_echoes",
                "{\"to\": \"34600000001\", \"id\": \"wamid.ECO1\", \"timestamp\": 1760868000, \"type\": \"text\"}"));

        assertThat(mapper.businessEchoesFrom(payload)).singleElement()
                .extracting(BusinessEcho::sentAt).isEqualTo(Instant.ofEpochSecond(1760868000));
    }

    @Test
    void unTimestampIlegibleDejaLaHoraSinValor() {
        WebhookPayload payload = read(echoPayload("smb_message_echoes",
                "{\"to\": \"34600000001\", \"id\": \"wamid.ECO1\", \"timestamp\": \"ayer\", \"type\": \"text\"}"));

        assertThat(mapper.businessEchoesFrom(payload)).singleElement().extracting(BusinessEcho::sentAt).isNull();
    }

    /**
     * history y smb_app_state_sync son campos de coexistencia que no son una respuesta del negocio: no pausan, con su
     * forma real (history[].threads[].messages[] y state_sync[] de contactos). Y un eco en otro campo tampoco cuenta.
     */
    @Test
    void soloElCampoSmbMessageEchoesCuenta() {
        String echo = "{\"to\": \"34600000001\", \"id\": \"wamid.ECO1\", \"timestamp\": \"1760868000\", \"type\": \"text\"}";

        assertThat(mapper.businessEchoesFrom(read(history("34600000001")))).isEmpty();
        assertThat(mapper.businessEchoesFrom(read(stateSync("34600000001")))).isEmpty();
        assertThat(mapper.businessEchoesFrom(read(echoPayload("history", echo)))).isEmpty();
        assertThat(mapper.businessEchoesFrom(read(echoPayload("smb_app_state_sync", echo)))).isEmpty();
        assertThat(mapper.businessEchoesFrom(read(echoPayload("messages", echo)))).isEmpty();
    }

    @Test
    void unEcoNoEsUnMensajeDelClienteNiUnAvisoDeEstado() {
        WebhookPayload payload = read(echoPayload("smb_message_echoes",
                "{\"to\": \"34600000001\", \"id\": \"wamid.ECO1\", \"timestamp\": \"1760868000\", \"type\": \"text\","
                        + " \"text\": {\"body\": \"hola\"}}"));

        assertThat(new IncomingMessageFromWebhookMapper().incomingMessagesFrom(payload)).isEmpty();
        assertThat(new DeliveryStatusFromWebhookMapper().deliveryStatusesFrom(payload)).isEmpty();
    }

    /** Lo que envía la API aparece solo como statuses (campo messages): nunca como eco. */
    @Test
    void unAvisoDeEstadoDeUnMensajeEnviadoPorLaApiNoEsUnEco() {
        WebhookPayload payload = read("""
                {"object": "whatsapp_business_account", "entry": [{"id": "1", "changes": [{"field": "messages", "value": {
                  "messaging_product": "whatsapp", "metadata": {"phone_number_id": "1234567890"},
                  "statuses": [{"id": "wamid.SALIDA", "status": "sent", "timestamp": "1760868000",
                                "recipient_id": "34600000001"}]}}]}]}""");

        assertThat(mapper.businessEchoesFrom(payload)).isEmpty();
    }

    @Test
    void descartaLosEcosRarosSinTumbarElResto() {
        WebhookPayload payload = read(echoPayload("smb_message_echoes", """
                {"to": "no es un teléfono", "id": "wamid.ECO0", "timestamp": "1760868000"},
                {"id": "wamid.ECO1", "timestamp": "1760868000"},
                {"to": "34600000001", "timestamp": "1760868000"},
                {"to": "34600000002", "id": "wamid.ECO2", "timestamp": "1760868000"}"""));

        assertThat(mapper.businessEchoesFrom(payload)).extracting(BusinessEcho::messageId).containsExactly("wamid.ECO2");
    }

    @Test
    void sinNumeroDelNegocioNoHayEco() {
        WebhookPayload payload = read("""
                {"object": "whatsapp_business_account", "entry": [{"id": "1", "changes": [{"field": "smb_message_echoes",
                  "value": {"message_echoes": [{"to": "34600000001", "id": "wamid.ECO1", "timestamp": "1"}]}}]}]}""");

        assertThat(mapper.businessEchoesFrom(payload)).isEmpty();
    }

    @Test
    void conUnPayloadVacioNoHayEcos() {
        assertThat(mapper.businessEchoesFrom(null)).isEmpty();
        assertThat(mapper.businessEchoesFrom(new WebhookPayload("whatsapp_business_account", null))).isEmpty();
    }

    /** history como lo documenta Meta: history[].threads[].messages[], con las fases y el progreso de la sincronización. */
    private static String history(String customer) {
        return """
                {"object": "whatsapp_business_account", "entry": [{"id": "100000000000999", "changes": [{
                  "field": "history", "value": {"messaging_product": "whatsapp",
                  "metadata": {"display_phone_number": "34960000000", "phone_number_id": "1234567890"},
                  "history": [{"metadata": {"phase": 0, "chunk_order": 1, "progress": 10},
                    "threads": [{"id": "%s", "messages": [
                      {"from": "34960000000", "to": "%s", "id": "wamid.HIST1", "timestamp": "1760868000", "type": "text",
                       "text": {"body": "¡Claro! Te esperamos a las 5."}, "history_context": {"status": "READ"}}]}]}]}}]}]}
                """.formatted(customer, customer);
    }

    /** smb_app_state_sync como lo documenta Meta: state_sync[] con contactos que se añaden o se quitan. */
    private static String stateSync(String customer) {
        return """
                {"object": "whatsapp_business_account", "entry": [{"id": "100000000000999", "changes": [{
                  "field": "smb_app_state_sync", "value": {"messaging_product": "whatsapp",
                  "metadata": {"display_phone_number": "34960000000", "phone_number_id": "1234567890"},
                  "state_sync": [{"type": "contact", "contact": {"full_name": "Lucía Pérez", "first_name": "Lucía",
                    "phone_number": "%s"}, "action": "add", "metadata": {"timestamp": "1760868000"}}]}}]}]}
                """.formatted(customer);
    }

    private static String echoPayload(String field, String echoes) {
        return """
                {"object": "whatsapp_business_account", "entry": [{"id": "100000000000999", "changes": [{
                  "field": "%s", "value": {"messaging_product": "whatsapp",
                  "metadata": {"display_phone_number": "34960000000", "phone_number_id": "1234567890"},
                  "message_echoes": [%s]}}]}]}""".formatted(field, echoes);
    }

    private static WebhookPayload read(String json) {
        return JsonMapper.builder().build().readValue(json, WebhookPayload.class);
    }
}
