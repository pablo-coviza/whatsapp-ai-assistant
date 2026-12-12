package com.pablocoviza.assistant.driving.web;

import com.pablocoviza.assistant.application.port.in.AnswerWebChatUseCase;
import com.pablocoviza.assistant.application.settings.WebChatSettings;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.WebChatQuestion;
import com.pablocoviza.assistant.driving.ClientIp;
import com.pablocoviza.assistant.domain.model.WebChatQuestion.Speaker;
import com.pablocoviza.assistant.domain.model.WebChatQuestion.Turn;
import com.pablocoviza.assistant.domain.model.WebChatReply;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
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
 * Los chats de la web (docs/chat-web-api.md): contestan en la misma llamada. POST /web/chat/{id} es el chat con ese
 * id; POST /web/chat, sin id, el de assistant.default-web-chat (el de Pablo: así lo llama su web). Solo existe si
 * hay algún chat encendido; un chat apagado o que no existe da 404. Lo que llega no se registra: ni el texto ni la
 * IP.
 *
 * <p>Antes de gastar nada: 413 si el cuerpo pasa de 16 KiB, leyendo como mucho eso; 400 si no es JSON, si la
 * conversación no es un UUID o si el mensaje está vacío o es demasiado largo para ese chat. Una cuota pasada da 429
 * con la respuesta fija, para que la web la enseñe.
 */
@RestController
@RequestMapping("/web/chat")
@Conditional(AnyWebChatEnabled.class)
public class WebChatController {

    static final int MAX_BODY_BYTES = 16 * 1024;
    private static final Pattern UUID = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    /** Lo único que se intenta leer como IPv6: dígitos hexadecimales, «:» y «.» (IPv4 dentro); nada de «%zona». */

    private final AnswerWebChatUseCase answerWebChat;
    private final WebChatRouting routing;
    private final JsonMapper jsonMapper = JsonMapper.builder(JsonFactory.builder()
                    .streamReadConstraints(StreamReadConstraints.builder()
                            .maxNestingDepth(8)
                            .maxStringLength(MAX_BODY_BYTES)
                            .build())
                    .build())
            .build();

    public WebChatController(AnswerWebChatUseCase answerWebChat, WebChatRouting routing) {
        this.answerWebChat = answerWebChat;
        this.routing = routing;
    }

    @PostMapping(path = {"", "/{chat}"}, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, String>> ask(@PathVariable(required = false) String chat,
            HttpServletRequest request) throws IOException {
        Optional<WebChatSettings> found = find(chat == null ? routing.defaultChat() : chat);
        if (found.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        WebChatSettings settings = found.get();
        if (request.getContentLengthLong() > MAX_BODY_BYTES) {
            return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).build();
        }
        byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        if (body.length > MAX_BODY_BYTES) {
            return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).build();
        }
        WebChatBody input;
        try {
            input = jsonMapper.readValue(body, WebChatBody.class);
        } catch (JacksonException e) {
            return ResponseEntity.badRequest().build();
        }
        if (input == null || input.conversacion() == null || !UUID.matcher(input.conversacion()).matches()
                || input.mensaje() == null || input.mensaje().isBlank()
                || input.mensaje().strip().length() > settings.maxMessageChars()) {
            return ResponseEntity.badRequest().build();
        }
        WebChatReply reply;
        try {
            reply = answerWebChat.answer(new WebChatQuestion(settings.business(), input.conversacion(),
                    input.mensaje().strip(), history(input.historial()), clientIp(request)));
        } catch (RuntimeException e) {
            // Ya registrado por el servicio, sin texto ni IP.
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("respuesta", settings.fallbackReply(), "tipo", "fija"));
        }
        return switch (reply.kind()) {
            case AI -> ResponseEntity.ok(Map.of("respuesta", reply.text(), "tipo", "ia"));
            case FALLBACK -> ResponseEntity.ok(Map.of("respuesta", reply.text(), "tipo", "fija"));
            case LIMIT -> ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body(Map.of("respuesta", reply.text(), "tipo", "limite"));
        };
    }

    private Optional<WebChatSettings> find(String chat) {
        if (!WebChatSettings.validId(chat)) {
            return Optional.empty();
        }
        return answerWebChat.chat(new BusinessId(chat));
    }

    /** Los turnos que no se entienden (sin texto o con otro «de») se descartan: es solo contexto. */
    private static List<Turn> history(List<WebChatBody.Turno> turns) {
        List<Turn> history = new ArrayList<>();
        if (turns == null) {
            return history;
        }
        for (WebChatBody.Turno turn : turns) {
            if (turn == null || turn.texto() == null || turn.texto().isBlank()) {
                continue;
            }
            if ("visitante".equals(turn.de())) {
                history.add(new Turn(Speaker.VISITOR, turn.texto()));
            } else if ("asistente".equals(turn.de())) {
                history.add(new Turn(Speaker.ASSISTANT, turn.texto()));
            }
        }
        return history;
    }

    /** La IP del visitante (ClientIp): la última de X-Forwarded-For, que pone Google; las IPv6, por su /64. */
    static String clientIp(HttpServletRequest request) {
        return ClientIp.of(request);
    }

    static String normalizeIp(String address) {
        return ClientIp.normalize(address);
    }
}
