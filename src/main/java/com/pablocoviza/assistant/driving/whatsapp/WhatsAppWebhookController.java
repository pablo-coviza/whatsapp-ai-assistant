package com.pablocoviza.assistant.driving.whatsapp;

import com.pablocoviza.assistant.application.port.in.AttendMessageUseCase;
import com.pablocoviza.assistant.application.port.in.RecordAccountUpdateUseCase;
import com.pablocoviza.assistant.application.port.in.RecordBusinessEchoUseCase;
import com.pablocoviza.assistant.application.port.in.RecordDeliveryStatusUseCase;
import com.pablocoviza.assistant.application.port.in.RecordMediaFailureUseCase;
import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.service.SafeErrors;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Webhook;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.WebhookResult;
import com.pablocoviza.assistant.domain.model.DeliveryStatus;
import com.pablocoviza.assistant.domain.model.IncomingMessage;
import com.pablocoviza.assistant.driving.whatsapp.dto.WebhookPayload;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;

/**
 * Webhook de la Cloud API de WhatsApp. Contesta 200 enseguida y atiende los
 * mensajes en segundo plano: si tarda, Meta reintenta y llegarían duplicados.
 *
 * <p>Antes de gastar nada en una petición: 401 sin leer el cuerpo si falta la
 * firma, y 413 si el cuerpo pasa de 4 MiB (Meta documenta webhooks de hasta
 * 3 MB), leyendo como mucho eso aunque no venga Content-Length.
 */
@RestController
@RequestMapping("/webhook/whatsapp")
public class WhatsAppWebhookController {

    private static final Logger log = LoggerFactory.getLogger(WhatsAppWebhookController.class);

    static final int MAX_BODY_BYTES = 4 * 1024 * 1024;
    private static final String SIGNATURE_PREFIX = "sha256=";

    private final WebhookSignatureVerifier signatureVerifier;
    private final IncomingMessageFromWebhookMapper mapper;
    private final AttendMessageUseCase attendMessage;
    private final DeliveryStatusFromWebhookMapper statusMapper;
    private final RecordDeliveryStatusUseCase recordStatus;
    private final BusinessEchoFromWebhookMapper echoMapper;
    private final RecordBusinessEchoUseCase recordEcho;
    private final AccountUpdateFromWebhookMapper accountMapper;
    private final RecordAccountUpdateUseCase recordAccount;
    private final RecordMediaFailureUseCase recordMediaFailure;
    private final Executor executor;
    private final WebhookPayloadReader payloadReader = new WebhookPayloadReader();
    private final AttentionTelemetry telemetry;
    private final byte[] verifyToken;

    public WhatsAppWebhookController(
            WebhookSignatureVerifier signatureVerifier,
            IncomingMessageFromWebhookMapper mapper,
            AttendMessageUseCase attendMessage,
            DeliveryStatusFromWebhookMapper statusMapper,
            RecordDeliveryStatusUseCase recordStatus,
            BusinessEchoFromWebhookMapper echoMapper,
            RecordBusinessEchoUseCase recordEcho,
            AccountUpdateFromWebhookMapper accountMapper,
            RecordAccountUpdateUseCase recordAccount,
            RecordMediaFailureUseCase recordMediaFailure,
            @Qualifier("attendExecutor") Executor attendExecutor,
            WebhookSettings settings,
            AttentionTelemetry telemetry) {
        this.signatureVerifier = signatureVerifier;
        this.mapper = mapper;
        this.attendMessage = attendMessage;
        this.statusMapper = statusMapper;
        this.recordStatus = recordStatus;
        this.echoMapper = echoMapper;
        this.recordEcho = recordEcho;
        this.accountMapper = accountMapper;
        this.recordAccount = recordAccount;
        this.recordMediaFailure = recordMediaFailure;
        this.executor = attendExecutor;
        this.telemetry = telemetry;
        this.verifyToken = settings.verifyToken().getBytes(StandardCharsets.UTF_8);
    }

    /** Verificación de la suscripción que hace Meta al configurar el webhook. */
    @GetMapping
    public ResponseEntity<String> verify(
            @RequestParam(name = "hub.mode", required = false) String mode,
            @RequestParam(name = "hub.verify_token", required = false) String token,
            @RequestParam(name = "hub.challenge", required = false) String challenge) {
        boolean valid = "subscribe".equals(mode) && token != null && challenge != null
                && MessageDigest.isEqual(verifyToken, token.getBytes(StandardCharsets.UTF_8));
        return valid
                ? ResponseEntity.ok(challenge)
                : ResponseEntity.status(HttpStatus.FORBIDDEN).build();
    }

    @PostMapping
    public ResponseEntity<Void> receive(
            HttpServletRequest request,
            @RequestHeader(name = "X-Hub-Signature-256", required = false) String signature) throws IOException {
        if (signature == null || !signature.startsWith(SIGNATURE_PREFIX)) {
            log.warn("Webhook rechazado: sin firma");
            telemetry.record(new Webhook(WebhookResult.SIN_FIRMA, null, 0, 0));
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (request.getContentLengthLong() > MAX_BODY_BYTES) {
            log.warn("Webhook rechazado: Content-Length por encima del tope");
            telemetry.record(new Webhook(WebhookResult.DEMASIADO_GRANDE, null, 0, 0));
            return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).build();
        }
        byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        if (body.length > MAX_BODY_BYTES) {
            log.warn("Webhook rechazado: cuerpo por encima del tope");
            telemetry.record(new Webhook(WebhookResult.DEMASIADO_GRANDE, (long) body.length, 0, 0));
            return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).build();
        }
        if (!signatureVerifier.isValid(body, signature)) {
            log.warn("Webhook rechazado: firma no válida");
            telemetry.record(new Webhook(WebhookResult.FIRMA_INVALIDA, (long) body.length, 0, 0));
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        WebhookPayload payload;
        try {
            payload = payloadReader.read(body);
        } catch (JacksonException e) {
            // Firmado pero ilegible o fuera de límites: 200 para que Meta no lo reintente sin fin.
            log.error("Webhook firmado con JSON no válido");
            telemetry.record(new Webhook(WebhookResult.JSON_INVALIDO, (long) body.length, 0, 0));
            return ResponseEntity.ok().build();
        }
        telemetry.record(new Webhook(WebhookResult.OK, (long) body.length, count(payload, true), count(payload, false)));
        logFields(payload);
        // Antes que los mensajes y en este hilo: si el negocio ya ha contestado, la pausa debe estar puesta
        // cuando se atienda el mensaje del cliente. Si falla, 500 para que Meta reintente (el eco es idempotente).
        try {
            echoMapper.businessEchoesFrom(payload).forEach(recordEcho::record);
        } catch (RuntimeException e) {
            log.error("No se pudo registrar un eco del negocio: {}", SafeErrors.describe(e));
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
        // Un account_update (el número del negocio se desconecta o se reconecta) también antes que los mensajes: un
        // mensaje del mismo lote ya se atiende con el número desconectado. Mismo criterio: si falla, 500 y Meta reintenta.
        try {
            accountMapper.accountUpdatesFrom(payload).forEach(recordAccount::record);
        } catch (RuntimeException e) {
            log.error("No se pudo registrar un account_update: {}", SafeErrors.describe(e));
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
        mapper.incomingMessagesFrom(payload).forEach(message -> executor.execute(() -> attend(message)));
        // Los medios que Meta no pudo descargar y no se sabe de quién son: solo se cuentan. Si falla, no es motivo
        // para que Meta reintente el webhook entero.
        try {
            mapper.orphanMediaFailuresFrom(payload).forEach(recordMediaFailure::record);
        } catch (RuntimeException e) {
            log.warn("No se pudo contar un medio fallido: {}", SafeErrors.describe(e));
        }
        statusMapper.deliveryStatusesFrom(payload).forEach(this::record);
        return ResponseEntity.ok().build();
    }

    /**
     * Qué trae el webhook, en recuentos, para ver en producción qué campos de coexistencia llegan de verdad:
     * messages, statuses y smb_message_echoes cuentan elementos; account_update, history y smb_app_state_sync, avisos
     * (uno por campo recibido), y otros, los demás campos. Nunca el nombre de un campo desconocido ni su contenido.
     */
    private static void logFields(WebhookPayload payload) {
        int messages = count(payload, true);
        int statuses = count(payload, false);
        int echoes = 0;
        int accountUpdates = 0;
        int history = 0;
        int stateSync = 0;
        int others = 0;
        if (payload != null && payload.entry() != null) {
            for (WebhookPayload.Entry entry : payload.entry()) {
                if (entry == null || entry.changes() == null) {
                    continue;
                }
                for (WebhookPayload.Change change : entry.changes()) {
                    if (change == null) {
                        continue;
                    }
                    String field = change.field();
                    if (AccountUpdateFromWebhookMapper.FIELD.equals(field)) {
                        accountUpdates++;
                    } else if ("history".equals(field)) {
                        history++;
                    } else if ("smb_app_state_sync".equals(field)) {
                        stateSync++;
                    } else if (BusinessEchoFromWebhookMapper.FIELD.equals(field)) {
                        echoes += change.value() == null || change.value().messageEchoes() == null
                                ? 0 : change.value().messageEchoes().size();
                    } else if (!"messages".equals(field)) {
                        others++;
                    }
                }
            }
        }
        log.info("Webhook recibido: messages={} statuses={} smb_message_echoes={} account_update={} history={}"
                + " smb_app_state_sync={} otros={}", messages, statuses, echoes, accountUpdates, history, stateSync, others);
    }

    /** Mensajes o avisos de estado que trae el webhook, contados antes de descartar nada. */
    private static int count(WebhookPayload payload, boolean messages) {
        if (payload == null || payload.entry() == null) {
            return 0;
        }
        return payload.entry().stream()
                .filter(entry -> entry.changes() != null)
                .flatMap(entry -> entry.changes().stream())
                .filter(change -> change.value() != null)
                .mapToInt(change -> {
                    List<?> items = messages ? change.value().messages() : change.value().statuses();
                    return items == null ? 0 : items.size();
                })
                .sum();
    }

    /** Solo una referencia y un evento: barato, va en el mismo hilo. Si falla, el webhook sigue. */
    private void record(DeliveryStatus status) {
        try {
            recordStatus.record(status);
        } catch (RuntimeException e) {
            log.error("No se pudo registrar un aviso de estado: {}", SafeErrors.describe(e));
        }
    }

    private void attend(IncomingMessage message) {
        try {
            attendMessage.attend(message);
        } catch (RuntimeException e) {
            // Ya registrado por el servicio, con la referencia del mensaje y sin datos personales.
        }
    }
}
