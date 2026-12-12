package com.pablocoviza.assistant.driving.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.domain.model.IncomingMessage;
import com.pablocoviza.assistant.domain.model.MediaRef;
import com.pablocoviza.assistant.domain.model.MessageType;
import com.pablocoviza.assistant.domain.model.OrphanMediaFailure;
import com.pablocoviza.assistant.driving.whatsapp.dto.WebhookPayload;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class IncomingMessageFromWebhookMapperTest {

    private final IncomingMessageFromWebhookMapper mapper = new IncomingMessageFromWebhookMapper();

    @Test
    void sacaTextosYAudiosYMarcaElRestoComoNoSoportado() {
        WebhookPayload payload = payload(List.of(
                new WebhookPayload.Message("34600000001", "wamid.1", "1792058400", "text", new WebhookPayload.Text("Hola")),
                new WebhookPayload.Message("34600000001", "wamid.2", "1792058401", "audio", null),
                new WebhookPayload.Message("34600000001", "wamid.3", "1792058402", "image", null)));

        List<IncomingMessage> messages = mapper.incomingMessagesFrom(payload);

        assertThat(messages).extracting(IncomingMessage::type)
                .containsExactly(MessageType.TEXT, MessageType.AUDIO, MessageType.UNSUPPORTED);
        assertThat(messages.getFirst().text()).isEqualTo("Hola");
        assertThat(messages.getFirst().phoneNumberId()).isEqualTo("1234567890");
        assertThat(messages.getFirst().sentAt()).isEqualTo(Instant.ofEpochSecond(1792058400));
    }

    /** Pulsaciones de botón y de lista, con la forma de la documentación de Meta: solo se lee el id. */
    @Test
    void sacaElIdDeLasPulsacionesDeBotonesYListas() throws Exception {
        WebhookPayload payload = new WebhookPayloadReader().read("""
                {"object": "whatsapp_business_account", "entry": [{"id": "1", "changes": [{"field": "messages", "value": {
                  "messaging_product": "whatsapp", "metadata": {"phone_number_id": "1234567890"},
                  "messages": [
                    {"context": {"from": "34960000000", "id": "wamid.ctx"}, "from": "34600000001", "id": "wamid.1",
                     "timestamp": "1792058400", "type": "interactive",
                     "interactive": {"type": "button_reply", "button_reply": {"id": "v1|ok|Q2f9xT_k3LmZ0aB7c-RwYe", "title": "Reservar"}}},
                    {"from": "34600000001", "id": "wamid.2", "timestamp": "1792058401", "type": "interactive",
                     "interactive": {"type": "list_reply", "list_reply": {"id": "v1|srv|s01", "title": "Corte", "description": "30 min"}}},
                    {"from": "34600000001", "id": "wamid.3", "timestamp": "1792058402", "type": "interactive",
                     "interactive": {"type": "nfm_reply", "nfm_reply": {"response_json": "{}"}}},
                    {"from": "34600000001", "id": "wamid.4", "timestamp": "1792058403", "type": "interactive",
                     "interactive": {"type": "button_reply", "button_reply": {"id": "%s"}}}
                  ]}}]}]}
                """.formatted("x".repeat(257)).getBytes(java.nio.charset.StandardCharsets.UTF_8));

        List<IncomingMessage> messages = mapper.incomingMessagesFrom(payload);

        assertThat(messages).extracting(IncomingMessage::type).containsExactly(MessageType.INTERACTIVE, MessageType.INTERACTIVE,
                MessageType.UNSUPPORTED, MessageType.UNSUPPORTED);
        assertThat(messages.get(0).choice()).isEqualTo(new IncomingMessage.Choice("v1|ok|Q2f9xT_k3LmZ0aB7c-RwYe",
                IncomingMessage.Choice.Source.BUTTON));
        assertThat(messages.get(1).choice()).isEqualTo(new IncomingMessage.Choice("v1|srv|s01", IncomingMessage.Choice.Source.LIST));
        assertThat(messages.get(0).text()).as("ni el título del botón").isEmpty();
        assertThat(messages.get(2).choice()).isNull();
        assertThat(messages.get(3).choice()).as("id más largo que el de un botón").isNull();
        assertThat(messages.get(0).toString()).doesNotContain("v1|ok");
    }

    @Test
    void ignoraLosAvisosDeEstadoSinMensajes() {
        WebhookPayload payload = new WebhookPayload("whatsapp_business_account", List.of(new WebhookPayload.Entry("1",
                List.of(new WebhookPayload.Change("messages",
                        new WebhookPayload.Value(new WebhookPayload.Metadata("1234567890"), null, null, null))))));

        assertThat(mapper.incomingMessagesFrom(payload)).isEmpty();
    }

    @Test
    void descartaUnMensajeConRemitenteRaroSinPerderElResto() {
        WebhookPayload payload = payload(List.of(
                new WebhookPayload.Message("no-es-un-numero", "wamid.1", "1792058400", "text", new WebhookPayload.Text("Hola")),
                new WebhookPayload.Message("34600000001", "wamid.2", "1792058401", "text", new WebhookPayload.Text("Buenas"))));

        assertThat(mapper.incomingMessagesFrom(payload)).extracting(IncomingMessage::messageId).containsExactly("wamid.2");
    }

    @Test
    void dejaElTimestampVacioSiNoEsValido() {
        WebhookPayload payload = payload(List.of(
                new WebhookPayload.Message("34600000001", "wamid.1", "ayer", "text", new WebhookPayload.Text("Hola"))));

        assertThat(mapper.incomingMessagesFrom(payload).getFirst().sentAt()).isNull();
    }

    @Test
    void toleraUnPayloadVacio() {
        assertThat(mapper.incomingMessagesFrom(null)).isEmpty();
        assertThat(mapper.incomingMessagesFrom(new WebhookPayload("x", null))).isEmpty();
    }

    private static WebhookPayload payload(List<WebhookPayload.Message> messages) {
        return new WebhookPayload("whatsapp_business_account", List.of(new WebhookPayload.Entry("1",
                List.of(new WebhookPayload.Change("messages",
                        new WebhookPayload.Value(new WebhookPayload.Metadata("1234567890"), messages, null, null))))));
    }

    /** El botón de respuesta rápida de una plantilla llega como mensaje de tipo button con su payload. */
    @Test
    void sacaElPayloadDelBotonDeUnaPlantilla() throws Exception {
        WebhookPayload payload = new WebhookPayloadReader().read("""
                {"object": "whatsapp_business_account", "entry": [{"id": "1", "changes": [{"field": "messages", "value": {
                  "messaging_product": "whatsapp", "metadata": {"phone_number_id": "1234567890"},
                  "messages": [
                    {"context": {"from": "34960000000", "id": "wamid.plantilla"}, "from": "34600000001", "id": "wamid.5",
                     "timestamp": "1792058400", "type": "button",
                     "button": {"payload": "v1|asiste|Q2f9xT_k3LmZ0aB7c-RwYe", "text": "Allí estaré"}},
                    {"from": "34600000001", "id": "wamid.6", "timestamp": "1792058401", "type": "button", "button": {"text": "x"}}
                  ]}}]}]}
                """.getBytes(java.nio.charset.StandardCharsets.UTF_8));

        List<IncomingMessage> messages = mapper.incomingMessagesFrom(payload);

        assertThat(messages).extracting(IncomingMessage::type).containsExactly(MessageType.INTERACTIVE, MessageType.UNSUPPORTED);
        assertThat(messages.get(0).choice()).isEqualTo(new IncomingMessage.Choice("v1|asiste|Q2f9xT_k3LmZ0aB7c-RwYe",
                IncomingMessage.Choice.Source.TEMPLATE));
        assertThat(messages.get(0).text()).as("ni el título del botón").isEmpty();
        assertThat(messages.get(1).choice()).isNull();
    }

    /** La nota de voz, con la forma de la referencia de Meta (webhooks/reference/messages/audio). */
    @Test
    void sacaLaReferenciaDelMedioDeUnaNotaDeVoz() throws Exception {
        List<IncomingMessage> messages = mapper.incomingMessagesFrom(messages("""
                {"from": "34600000001", "id": "wamid.1", "timestamp": "1792058400", "type": "audio",
                 "audio": {"mime_type": "audio/ogg; codecs=opus", "sha256": "c2hhMjU2LWRlLXBydWViYQ==",
                           "id": "1000000000000987", "url": "https://lookaside.fbsbx.com/whatsapp_business/attachments/?mid=1",
                           "voice": true}}
                """));

        assertThat(messages).singleElement().satisfies(message -> {
            assertThat(message.type()).isEqualTo(MessageType.AUDIO);
            assertThat(message.text()).isEmpty();
            assertThat(message.media()).isEqualTo(new MediaRef("1000000000000987", "audio/ogg; codecs=opus", true));
            assertThat(message.mediaFailed()).isFalse();
            assertThat(message.toString()).as("el id del medio no se escribe en logs").doesNotContain("1000000000000987");
        });
    }

    /** Un audio reenviado o un fichero de audio: mismo tipo, sin la marca de nota de voz y con otro formato. */
    @Test
    void unAudioReenviadoLlevaSuFormatoYNoEsNotaDeVoz() throws Exception {
        List<IncomingMessage> messages = mapper.incomingMessagesFrom(messages("""
                {"from": "34600000001", "id": "wamid.1", "timestamp": "1792058400", "type": "audio",
                 "audio": {"mime_type": "Audio/MPEG", "sha256": "x", "id": "1000000000000988", "voice": false}},
                {"from": "34600000001", "id": "wamid.2", "timestamp": "1792058401", "type": "audio",
                 "audio": {"id": "1000000000000989"}}
                """));

        assertThat(messages).extracting(IncomingMessage::media).containsExactly(
                new MediaRef("1000000000000988", "audio/mpeg", false),
                new MediaRef("1000000000000989", "", false));
    }

    /** El id del medio acaba en una URL de Meta: solo cifras. Sin id válido, el audio llega sin referencia. */
    @Test
    void unAudioSinIdOConUnIdQueNoSonCifrasNoLlevaReferencia() throws Exception {
        List<IncomingMessage> messages = mapper.incomingMessagesFrom(messages("""
                {"from": "34600000001", "id": "wamid.1", "timestamp": "1792058400", "type": "audio",
                 "audio": {"mime_type": "audio/ogg; codecs=opus", "id": "../v25.0/me", "voice": true}},
                {"from": "34600000001", "id": "wamid.2", "timestamp": "1792058401", "type": "audio",
                 "audio": {"mime_type": "audio/ogg; codecs=opus", "voice": true}},
                {"from": "34600000001", "id": "wamid.3", "timestamp": "1792058402", "type": "audio"},
                {"from": "34600000001", "id": "wamid.4", "timestamp": "1792058403", "type": "audio",
                 "audio": {"mime_type": "audio/ogg; codecs=opus", "id": "%s", "voice": true}}
                """.formatted("1".repeat(41))));

        assertThat(messages).extracting(IncomingMessage::type).containsOnly(MessageType.AUDIO);
        assertThat(messages).extracting(IncomingMessage::media).containsOnlyNulls();
    }

    /** Solo un audio lleva referencia: de una imagen o un documento no se lee nada. */
    @Test
    void loQueNoEsUnAudioNoLlevaReferencia() throws Exception {
        List<IncomingMessage> messages = mapper.incomingMessagesFrom(messages("""
                {"from": "34600000001", "id": "wamid.1", "timestamp": "1792058400", "type": "image",
                 "image": {"mime_type": "image/jpeg", "id": "1000000000000990"},
                 "audio": {"mime_type": "audio/ogg; codecs=opus", "id": "1000000000000991", "voice": true}}
                """));

        assertThat(messages).singleElement().extracting(IncomingMessage::media).isNull();
    }

    /** Del audio no se leen la URL de descarga ni el sha256, y de un error, solo el código. */
    @Test
    void elDtoSoloLeeLoQueHaceFalta() {
        assertThat(Arrays.stream(WebhookPayload.Audio.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactlyInAnyOrder("id", "mimeType", "voice");
        assertThat(Arrays.stream(WebhookPayload.MessageError.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("code");
    }

    /**
     * El 131052 (Meta no pudo descargar el medio) no tiene forma documentada: se busca solo el código, en los
     * errores del mensaje, sea del tipo que sea.
     */
    @Test
    void reconoceElError131052EnUnMensaje() throws Exception {
        List<IncomingMessage> messages = mapper.incomingMessagesFrom(messages("""
                {"from": "34600000001", "id": "wamid.1", "timestamp": "1792058400", "type": "audio",
                 "errors": [{"code": 131052, "title": "Media download error",
                             "message": "Media download error", "error_data": {"details": "Failed to download"}}]},
                {"from": "34600000001", "id": "wamid.2", "timestamp": "1792058401", "type": "unsupported",
                 "errors": [{"code": 131052, "title": "Media download error"}], "unsupported": {"type": "unknown"}},
                {"from": "34600000001", "id": "wamid.3", "timestamp": "1792058402", "type": "image",
                 "errors": [{"code": 131051}, {"code": 131052}]}
                """));

        assertThat(messages).extracting(IncomingMessage::type)
                .containsExactly(MessageType.AUDIO, MessageType.UNSUPPORTED, MessageType.UNSUPPORTED);
        assertThat(messages).extracting(IncomingMessage::mediaFailed).containsExactly(true, true, true);
        assertThat(mapper.orphanMediaFailuresFrom(messages("""
                {"from": "34600000001", "id": "wamid.1", "timestamp": "1792058400", "type": "audio",
                 "errors": [{"code": 131052}]}
                """))).as("con id y remitente se atiende como mensaje, no se cuenta aparte").isEmpty();
    }

    /** 131051 (tipo no soportado) y 131060 (mensaje no disponible) siguen como hoy. */
    @Test
    void otrosCodigosDeErrorNoCuentanComoMedioFallido() throws Exception {
        WebhookPayload payload = messages("""
                {"from": "34600000001", "id": "wamid.1", "timestamp": "1792058400", "type": "unsupported",
                 "errors": [{"code": 131051, "title": "Message type unknown"}]},
                {"from": "34600000001", "id": "wamid.2", "timestamp": "1792058401", "type": "unsupported",
                 "errors": [{"code": 131060}, {"title": "sin código"}]},
                {"id": "wamid.3", "timestamp": "1792058402", "type": "unsupported", "errors": [{"code": 131060}]},
                {"from": "34600000001", "id": "wamid.4", "timestamp": "1792058403", "type": "audio", "errors": []}
                """);

        assertThat(mapper.incomingMessagesFrom(payload)).extracting(IncomingMessage::mediaFailed)
                .containsExactly(false, false, false);
        assertThat(mapper.orphanMediaFailuresFrom(payload)).isEmpty();
    }

    /**
     * Un 131052 sin id o sin remitente no se puede contestar: no es un mensaje, pero se cuenta, con el número del
     * negocio y nada más. Lo mismo si llega en los errores del aviso, que solo trae metadata y errors.
     */
    @Test
    void unError131052SinIdOSinRemitenteSeCuentaAparte() throws Exception {
        WebhookPayload payload = new WebhookPayloadReader().read("""
                {"object": "whatsapp_business_account", "entry": [{"id": "1", "changes": [
                  {"field": "messages", "value": {"messaging_product": "whatsapp", "metadata": {"phone_number_id": "1234567890"},
                    "messages": [
                      {"id": "wamid.1", "timestamp": "1792058400", "type": "audio", "errors": [{"code": 131052}]},
                      {"from": "34600000001", "timestamp": "1792058401", "type": "unsupported", "errors": [{"code": 131052}]},
                      {"from": "usuario.sin.telefono", "id": "wamid.3", "timestamp": "1792058402", "type": "audio",
                       "errors": [{"code": 131052}]},
                      {"from": "no-es-un-numero", "id": "wamid.4", "timestamp": "1792058403", "type": "text", "text": {"body": "Hola"}}
                    ]}},
                  {"field": "messages", "value": {"messaging_product": "whatsapp", "metadata": {"phone_number_id": "1234567891"},
                    "errors": [{"code": 131052, "title": "Media download error", "error_data": {"details": "x"}}]}},
                  {"field": "messages", "value": {"messaging_product": "whatsapp", "metadata": {"phone_number_id": "1234567892"},
                    "errors": [{"code": 130429}]}},
                  {"field": "messages", "value": {"messaging_product": "whatsapp", "errors": [{"code": 131052}]}},
                  {"field": "smb_message_echoes", "value": {"messaging_product": "whatsapp",
                    "metadata": {"phone_number_id": "1234567893"}, "errors": [{"code": 131052}]}}
                ]}]}
                """.getBytes(StandardCharsets.UTF_8));

        assertThat(mapper.incomingMessagesFrom(payload)).isEmpty();
        assertThat(mapper.orphanMediaFailuresFrom(payload)).containsExactly(
                new OrphanMediaFailure("1234567890"), new OrphanMediaFailure("1234567890"),
                new OrphanMediaFailure("1234567890"), new OrphanMediaFailure("1234567891"));
        assertThat(mapper.orphanMediaFailuresFrom(null)).isEmpty();
    }

    private static WebhookPayload messages(String messagesJson) throws Exception {
        return new WebhookPayloadReader().read("""
                {"object": "whatsapp_business_account", "entry": [{"id": "1", "changes": [{"field": "messages", "value": {
                  "messaging_product": "whatsapp", "metadata": {"phone_number_id": "1234567890"},
                  "messages": [%s]}}]}]}
                """.formatted(messagesJson).getBytes(StandardCharsets.UTF_8));
    }
}
