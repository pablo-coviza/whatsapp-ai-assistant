package com.pablocoviza.assistant.driving.web;

import com.pablocoviza.assistant.application.port.in.TranscribeWebChatAudioUseCase;
import com.pablocoviza.assistant.application.settings.WebChatAudioSettings;
import com.pablocoviza.assistant.application.settings.WebChatSettings;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.WebChatAudio;
import com.pablocoviza.assistant.domain.model.WebChatTranscript;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * El micrófono de los chats de la web (docs/chat-web-api.md, «Audio»): recibe un audio y devuelve su texto, para
 * que el visitante lo vea en la caja y lo envíe él. POST /web/chat-audio/{id} es el chat con ese id; POST /web/chat-audio, sin
 * id, el de assistant.default-web-chat. Un chat apagado, que no existe o sin el audio encendido da 404. Lo que llega
 * no se registra: ni el audio, ni el texto, ni la IP. La ruta empieza por /web/chat a propósito: así la exclusión
 * «peticiones-navegador» (infra/modulos/observabilidad/main.tf), que compara por subcadena, deja también estas
 * peticiones fuera del registro donde Cloud Run apunta la IP (BrowserRequestsExclusionTest), y no choca con
 * /web/chat/{id}, que es otro segmento.
 *
 * <p>Antes de gastar nada: 413 si el cuerpo pasa de lo que cabe (el audio más largo que admite ese chat, en base64),
 * leyendo como mucho eso; 400 si no es JSON, si la conversación no es un UUID, si el audio no es base64 o si falta el
 * tipo o la duración. La respuesta lleva siempre «tipo», para que la web sepa qué decir: ok (200, con «texto»),
 * vacia (200, no se entendió nada), limite (429), largo (413), formato (415) y fallo (503).
 */
@RestController
@RequestMapping("/web/chat-audio")
@Conditional(AnyWebChatEnabled.class)
public class WebChatAudioController {

    /** Lo que ocupa el resto del JSON, alrededor del audio. */
    private static final int ENVELOPE_BYTES = 1024;
    /** Lo más que puede admitir cualquier chat: el tope de una llamada a Chirp 3 (10 MB), con margen. */
    static final int MAX_AUDIO_BYTES = 8 * 1024 * 1024;
    private static final Pattern UUID = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final Pattern MIME = Pattern.compile("[a-z0-9!#$&^_.+-]+/[a-z0-9!#$&^_.+-]+( ?;[ a-z0-9=,.\"_-]{0,60})?");
    /** Diez minutos: de ahí para arriba no es una duración, es un número cualquiera. */
    private static final long MAX_DECLARED_MS = 600_000;

    private final TranscribeWebChatAudioUseCase transcribeAudio;
    private final WebChatRouting routing;
    private final JsonMapper jsonMapper = JsonMapper.builder(JsonFactory.builder()
                    .streamReadConstraints(StreamReadConstraints.builder()
                            .maxNestingDepth(4)
                            .maxStringLength(maxBodyBytes(MAX_AUDIO_BYTES))
                            .build())
                    .build())
            .build();

    public WebChatAudioController(TranscribeWebChatAudioUseCase transcribeAudio, WebChatRouting routing) {
        this.transcribeAudio = transcribeAudio;
        this.routing = routing;
    }

    @PostMapping(path = {"", "/{chat}"}, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, String>> transcribe(@PathVariable(required = false) String chat,
            HttpServletRequest request) throws IOException {
        String id = chat == null ? routing.defaultChat() : chat;
        Optional<WebChatAudioSettings> found = WebChatSettings.validId(id)
                ? transcribeAudio.audio(new BusinessId(id)) : Optional.empty();
        if (found.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        WebChatAudioSettings settings = found.get();
        int maxBody = maxBodyBytes(Math.min(settings.maxBytes(), MAX_AUDIO_BYTES));
        if (request.getContentLengthLong() > maxBody) {
            return reply(HttpStatus.CONTENT_TOO_LARGE, "largo");
        }
        byte[] body = request.getInputStream().readNBytes(maxBody + 1);
        if (body.length > maxBody) {
            return reply(HttpStatus.CONTENT_TOO_LARGE, "largo");
        }
        WebChatAudioBody input;
        try {
            input = jsonMapper.readValue(body, WebChatAudioBody.class);
        } catch (JacksonException e) {
            return ResponseEntity.badRequest().build();
        }
        if (input == null || input.conversacion() == null || !UUID.matcher(input.conversacion()).matches()
                || input.audio() == null || input.audio().isEmpty()
                || input.tipo() == null || !MIME.matcher(input.tipo().strip().toLowerCase(java.util.Locale.ROOT)).matches()
                || input.duracion_ms() == null || input.duracion_ms() < 1 || input.duracion_ms() > MAX_DECLARED_MS) {
            return ResponseEntity.badRequest().build();
        }
        byte[] audio;
        try {
            audio = Base64.getDecoder().decode(input.audio());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
        WebChatTranscript transcript = transcribeAudio.transcribe(new WebChatAudio(settings.chat(),
                input.conversacion(), audio, input.tipo(), Duration.ofMillis(input.duracion_ms()),
                WebChatController.clientIp(request)));
        return switch (transcript.kind()) {
            case HEARD -> ResponseEntity.ok(Map.of("texto", transcript.text(), "tipo", "ok"));
            case UNCLEAR -> ResponseEntity.ok(Map.of("texto", "", "tipo", "vacia"));
            case LIMIT -> reply(HttpStatus.TOO_MANY_REQUESTS, "limite");
            case TOO_LONG -> reply(HttpStatus.CONTENT_TOO_LARGE, "largo");
            case UNSUPPORTED -> reply(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "formato");
            case FAILED -> reply(HttpStatus.SERVICE_UNAVAILABLE, "fallo");
        };
    }

    /** El audio en base64 (cuatro caracteres por cada tres bytes) y el resto del JSON. */
    static int maxBodyBytes(int maxAudioBytes) {
        return (maxAudioBytes + 2) / 3 * 4 + ENVELOPE_BYTES;
    }

    private static ResponseEntity<Map<String, String>> reply(HttpStatus status, String kind) {
        return ResponseEntity.status(status).body(Map.of("texto", "", "tipo", kind));
    }
}
