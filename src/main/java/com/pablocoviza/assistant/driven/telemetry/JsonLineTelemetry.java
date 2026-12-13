package com.pablocoviza.assistant.driven.telemetry;

import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.service.SafeErrors;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.AccountEvent;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.AiAttempt;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Attention;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Booking;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.BusinessPause;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.BookingStep;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.BookingEntry;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.CircuitChanged;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.MediaFailed;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.MessageReceived;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Origin;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaCrossed;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Reminder;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.SendReason;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Signup;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.VoiceChannel;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.VoiceTranscription;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.SignupResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.SignupStep;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.WebChat;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.WebChatReason;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Webhook;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Wire;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.WhatsAppSend;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.WhatsAppStatus;
import com.pablocoviza.assistant.domain.model.AiStopReason;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.TokenUsage;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.NoticeEmailed;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Panel;

/**
 * Escribe cada evento como una línea JSON en el logger asistente.eventos, con
 * los nombres de campo de los JSON Schema de src/main/resources/eventos. Un
 * sink de Cloud Logging los lleva al bucket de eventos. Si algo falla al
 * escribir, se registra la clase del error y la atención sigue.
 */
public class JsonLineTelemetry implements AttentionTelemetry {

    static final String LOGGER = "asistente.eventos";
    private static final Logger log = LoggerFactory.getLogger(LOGGER);
    private static final DateTimeFormatter TS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** Los motivos de envío que llegaron con las notas de voz (whatsapp_envio v9). */
    private static final java.util.Set<SendReason> VOICE_SEND_REASONS = java.util.EnumSet.of(SendReason.FIJA_MEDIO_FALLIDO,
            SendReason.FIJA_AUDIO_NO_ADMITIDO, SendReason.FIJA_AUDIO_TOPE, SendReason.FIJA_AUDIO_FALLIDO,
            SendReason.FIJA_AUDIO_LARGO, SendReason.FIJA_AUDIO_VACIO, SendReason.FIJA_AUDIO_NO_SABE,
            SendReason.FIJA_AUDIO_BAJA);

    /** Los topes de las notas de voz (cuota v2). */
    private static final java.util.Set<TelemetryEvent.QuotaKind> VOICE_QUOTA_KINDS = java.util.EnumSet.of(
            TelemetryEvent.QuotaKind.AUDIO_CONTACTO_DIARIO, TelemetryEvent.QuotaKind.VOZ_80, TelemetryEvent.QuotaKind.VOZ_100,
            TelemetryEvent.QuotaKind.NOTAS_DEMO);

    private final String appVersion;
    private final String environment;
    private final Clock clock;
    private final Consumer<String> sink;

    public JsonLineTelemetry(String appVersion, String environment, Clock clock) {
        this(appVersion, environment, clock, log::info);
    }

    JsonLineTelemetry(String appVersion, String environment, Clock clock, Consumer<String> sink) {
        this.appVersion = appVersion;
        this.environment = environment;
        this.clock = clock;
        this.sink = sink;
    }

    @Override
    public void record(TelemetryEvent event) {
        try {
            sink.accept(JSON.writeValueAsString(toMap(event)));
        } catch (RuntimeException e) {
            LoggerFactory.getLogger(JsonLineTelemetry.class).error("No se pudo escribir un evento: {}", SafeErrors.describe(e));
        }
    }

    Map<String, Object> toMap(TelemetryEvent event) {
        Map<String, Object> m = new LinkedHashMap<>();
        switch (event) {
            case Webhook e -> {
                envelope(m, "webhook");
                m.put("resultado", e.result().wire());
                m.put("bytes", e.bytes());
                m.put("mensajes", e.messages());
                m.put("estados", e.statuses());
            }
            case MessageReceived e -> {
                envelope(m, "mensaje_recibido");
                m.put("negocio", business(e.business()));
                m.put("contacto", contact(e.contact()));
                m.put("ref_mensaje", e.messageRef());
                m.put("tipo", e.kind().wire());
                m.put("caracteres", e.characters());
                m.put("ts_meta", e.sentAt() == null ? null : TS.format(e.sentAt().truncatedTo(ChronoUnit.MILLIS)));
                m.put("retraso_webhook_ms", e.webhookDelayMs());
                m.put("duplicado", e.duplicate());
            }
            case AiAttempt e -> {
                envelope(m, "ia_intento");
                m.put("negocio", business(e.business()));
                m.put("ref_mensaje", e.messageRef());
                m.put("proveedor", e.provider());
                m.put("modelo_pedido", e.requestedModel());
                m.put("modelo_servido", e.servedModel());
                m.put("eslabon", e.link());
                m.put("intento", e.attempt());
                m.put("resultado", e.result().wire());
                m.put("stop_reason", stopReason(e.stopReason()));
                m.put("latencia_ms", e.latencyMs());
                m.put("tokens", tokens(e.tokens()));
                m.put("coste_usd_micros", e.costUsdMicros());
                m.put("max_tokens", e.maxTokens());
                m.put("esfuerzo", e.effort());
                m.put("razonamiento", e.reasoning());
                m.put("ficha_version", null);
                m.put("prompt_version", null);
            }
            case Attention e -> {
                // pausa_negocio solo existe desde el esquema v2, cita desde el v3, persona desde el v4, no_sabe,
                // validador y los campos del validador desde el v5, queja, insulto y salud desde el v6, agenda_caida
                // desde el v7, excluido y callado desde el v8, numero_desconectado y demo_saludo desde el v9 y
                // medio_fallido desde el v10; el resto sigue en v1, sin cambios. Lo que vino de un audio va siempre en
                // v10, con cualquier motivo: es el que lleva el origen y el coste de la voz.
                int version = switch (e.reason()) {
                    case PAUSA_NEGOCIO -> 2;
                    case CITA -> 3;
                    case PERSONA -> 4;
                    case NO_SABE, VALIDADOR -> 5;
                    case QUEJA, INSULTO, SALUD -> 6;
                    case AGENDA_CAIDA -> 7;
                    case EXCLUIDO, CALLADO -> 8;
                    case NUMERO_DESCONECTADO, DEMO_SALUDO -> 9;
                    case MEDIO_FALLIDO, AUDIO_NO_ADMITIDO, AUDIO_TOPE, AUDIO_FALLIDO, AUDIO_LARGO, AUDIO_VACIO,
                            AUDIO_NO_SABE, AUDIO_REPETIDO, AUDIO_BAJA -> 10;
                    case null, default -> 1;
                };
                if (e.guardBlocks() > 0) {
                    version = Math.max(version, 5);
                }
                if (e.origin() == Origin.AUDIO) {
                    version = 10;
                }
                envelope(m, "atencion", version);
                m.put("negocio", business(e.business()));
                m.put("contacto", contact(e.contact()));
                m.put("ref_mensaje", e.messageRef());
                m.put("resultado", wire(e.outcome()));
                m.put("motivo", wire(e.reason()));
                m.put("eslabon", e.link());
                m.put("proveedor", e.provider());
                m.put("modo", wire(e.mode()));
                m.put("intentos_ia", e.aiAttempts());
                m.put("latencia_ms", e.latencyMs());
                m.put("coste_ia_usd_micros", e.aiCostUsdMicros());
                m.put("respuestas_mes", e.monthReplies());
                m.put("aviso_ia", e.aiNotice());
                m.put("ficha_version", null);
                m.put("prompt_version", null);
                m.put("error_clase", e.errorClass());
                if (version >= 5) {
                    m.put("bloqueos_validador", e.guardBlocks());
                    m.put("regla_validador", wire(e.guardRule()));
                }
                if (version >= 10) {
                    m.put("origen", e.origin().wire());
                    m.put("coste_voz_usd_micros", e.voiceCostUsdMicros());
                }
            }
            case WhatsAppSend e -> {
                // El motivo cita solo existe en el esquema v2, fija_persona en el v3, fija_no_sabe y fija_validador en
                // el v4, fija_traspaso en el v5, fija_agenda_caida en el v6 y fija_demo en el v7; el resto sigue en v1.
                // Sin contacto (un traspaso por salud, I10), solo el v8 lo admite. Los motivos de las notas de voz
                // solo existen en el v9, que también admite el contacto a null.
                envelope(m, "whatsapp_envio", VOICE_SEND_REASONS.contains(e.reason()) ? 9
                        : e.contact() == null ? 8 : switch (e.reason()) {
                    case CITA -> 2;
                    case FIJA_PERSONA -> 3;
                    case FIJA_NO_SABE, FIJA_VALIDADOR -> 4;
                    case FIJA_TRASPASO -> 5;
                    case FIJA_AGENDA_CAIDA -> 6;
                    case FIJA_DEMO -> 7;
                    default -> 1;
                });
                m.put("negocio", business(e.business()));
                m.put("contacto", contact(e.contact()));
                m.put("ref_mensaje", e.messageRef());
                m.put("ref_salida", e.outgoingRef());
                m.put("tipo", e.kind().wire());
                m.put("motivo", e.reason().wire());
                m.put("resultado", e.result().wire());
                m.put("codigo_error_meta", e.metaErrorCode());
                m.put("latencia_ms", e.latencyMs());
                m.put("dentro_ventana", e.withinWindow());
            }
            case QuotaCrossed e -> {
                // Los topes de las notas de voz son de la versión 2; los de siempre siguen en la 1.
                envelope(m, "cuota", VOICE_QUOTA_KINDS.contains(e.kind()) ? 2 : 1);
                m.put("negocio", business(e.business()));
                m.put("contacto", contact(e.contact()));
                m.put("tipo", e.kind().wire());
                m.put("valor", e.value());
                m.put("umbral", e.threshold());
                m.put("unidad", e.unit().wire());
            }
            case WhatsAppStatus e -> {
                envelope(m, "whatsapp_estado");
                m.put("negocio", business(e.business()));
                m.put("ref_salida", e.outgoingRef());
                m.put("estado", e.state().name().toLowerCase());
                m.put("ts_meta", e.metaTs() == null ? null : TS.format(e.metaTs().truncatedTo(ChronoUnit.MILLIS)));
                m.put("codigo_error_meta", e.metaErrorCode());
                m.put("facturable", e.billable());
                m.put("categoria", wire(e.category()));
                m.put("tipo_precio", wire(e.priceType()));
            }
            case BusinessPause e -> {
                envelope(m, "pausa_negocio");
                m.put("negocio", business(e.business()));
                m.put("contacto", contact(e.contact()));
                m.put("ref_mensaje", e.messageRef());
                m.put("tipo", e.kind().wire());
                m.put("pausa_hasta", e.until() == null ? null : TS.format(e.until().truncatedTo(ChronoUnit.MILLIS)));
            }
            case Booking e -> {
                // cita v2 desde la frase en una línea (sugerencia y entendio_*); v1 ya no se emite. Los pasos asiste y
                // permiso y la entrada plantilla (los recordatorios) solo existen en v3.
                boolean v3 = e.step() == BookingStep.ASISTE || e.step() == BookingStep.PERMISO
                        || e.entry() == BookingEntry.PLANTILLA;
                envelope(m, "cita", v3 ? 3 : 2);
                m.put("negocio", business(e.business()));
                m.put("contacto", contact(e.contact()));
                m.put("ref_mensaje", e.messageRef());
                m.put("paso", e.step().wire());
                m.put("accion", wire(e.action()));
                m.put("servicio", e.service());
                m.put("entrada", e.entry().wire());
                m.put("antelacion_min", e.leadMinutes());
                m.put("entendio_servicio", e.understood() == null ? null : e.understood().service());
                m.put("entendio_dia", e.understood() == null ? null : e.understood().day());
                m.put("entendio_hora", e.understood() == null ? null : e.understood().time());
            }
            case WebChat e -> {
                // El motivo validador y sus campos solo existen en el esquema v2; el resto sigue en v1.
                int version = e.guardBlocks() > 0 || e.reason() == WebChatReason.VALIDADOR ? 2 : 1;
                envelope(m, "chat_web", version);
                m.put("negocio", business(e.business()));
                m.put("conversacion", contact(e.conversation()));
                m.put("ref_mensaje", e.messageRef());
                m.put("resultado", e.outcome().wire());
                m.put("motivo", e.reason().wire());
                m.put("eslabon", e.link());
                m.put("proveedor", e.provider());
                m.put("modo", wire(e.mode()));
                m.put("intentos_ia", e.aiAttempts());
                m.put("caracteres", e.characters());
                m.put("turnos_historial", e.historyTurns());
                m.put("latencia_ms", e.latencyMs());
                m.put("coste_ia_usd_micros", e.aiCostUsdMicros());
                m.put("error_clase", e.errorClass());
                if (version >= 2) {
                    m.put("bloqueos_validador", e.guardBlocks());
                    m.put("regla_validador", wire(e.guardRule()));
                }
            }
            case CircuitChanged e -> {
                envelope(m, "circuito");
                m.put("dependencia", e.dependency());
                m.put("de", e.from().wire());
                m.put("a", e.to().wire());
            }
            case NoticeEmailed e -> {
                envelope(m, "aviso_negocio");
                m.put("negocio", business(e.business()));
                m.put("tipo", e.kind());
                m.put("resultado", e.result().wire());
            }
            case Panel e -> {
                envelope(m, "panel");
                m.put("negocio", e.business() == null ? null : business(e.business()));
                m.put("accion", e.action().wire());
                m.put("resultado", e.result().wire());
            }
            case Reminder e -> {
                envelope(m, "recordatorio");
                m.put("negocio", business(e.business()));
                m.put("contacto", contact(e.contact()));
                m.put("via", e.via().wire());
                m.put("resultado", e.result().wire());
                m.put("codigo_error_meta", e.metaErrorCode());
                m.put("antelacion_min", e.leadMinutes());
            }
            case Signup e -> {
                // El paso ventana y los resultados cancelado, error_meta y numero_de_otro_negocio solo existen en el
                // esquema v2, y en_curso y limite en el v3; el resto sigue en v1.
                boolean v3 = e.result() == SignupResult.EN_CURSO || e.result() == SignupResult.LIMITE;
                boolean v2 = e.step() == SignupStep.VENTANA || e.result() == SignupResult.CANCELADO
                        || e.result() == SignupResult.ERROR_META || e.result() == SignupResult.NUMERO_DE_OTRO_NEGOCIO;
                envelope(m, "alta", v3 ? 3 : v2 ? 2 : 1);
                m.put("negocio", business(e.business()));
                m.put("paso", e.step().wire());
                m.put("resultado", e.result().wire());
                m.put("registrado", e.registered());
                m.put("codigo_error_meta", e.metaErrorCode());
                m.put("latencia_ms", e.latencyMs());
            }
            case VoiceTranscription e -> {
                // El canal y los topes del chat de la web solo existen en el esquema v2; lo de WhatsApp sigue en v1.
                boolean web = e.channel() == VoiceChannel.WEB;
                envelope(m, "transcripcion", web ? 2 : 1);
                m.put("negocio", business(e.business()));
                m.put("ref_mensaje", e.messageRef());
                m.put("resultado", e.result().wire());
                m.put("nota_de_voz", e.voiceNote());
                // En segundos con milésimas, sin ceros de más y sin notación científica (20 s es 20, no 2E+1).
                m.put("duracion_s", e.duration() == null ? null
                        : new java.math.BigDecimal(java.math.BigDecimal.valueOf(e.duration().toMillis(), 3)
                                .stripTrailingZeros().toPlainString()));
                m.put("segundos_facturados", e.billedSeconds());
                m.put("idioma", e.language());
                m.put("ms_descarga", e.downloadMs());
                m.put("ms_transcripcion", e.transcriptionMs());
                m.put("coste_usd_micros", e.costUsdMicros());
                m.put("coste_sin_sumar", e.costNotAdded());
                m.put("bytes", e.bytes());
                if (web) {
                    m.put("canal", e.channel().wire());
                }
            }
            case MediaFailed e -> {
                envelope(m, "medio_fallido");
                m.put("negocio", business(e.business()));
                m.put("codigo", e.metaErrorCode());
            }
            case AccountEvent e -> {
                envelope(m, "whatsapp_cuenta");
                m.put("negocio", business(e.business()));
                m.put("tipo", lower(e.kind()));
                m.put("motivo", lower(e.reason()));
                m.put("iniciado_por", lower(e.initiatedBy()));
                m.put("resultado", e.result().wire());
            }
        }
        return m;
    }

    private void envelope(Map<String, Object> m, String event) {
        envelope(m, event, 1);
    }

    private void envelope(Map<String, Object> m, String event, int schemaVersion) {
        m.put("evento", event);
        m.put("schema_version", schemaVersion);
        m.put("ts", TS.format(Instant.now(clock).truncatedTo(ChronoUnit.MILLIS)));
        m.put("app_version", appVersion);
        m.put("entorno", environment);
    }

    private static String business(BusinessId business) {
        return business == null ? null : business.value();
    }

    private static String contact(ContactPseudonym contact) {
        return contact == null ? null : contact.value();
    }

    private static String wire(Wire value) {
        return value == null ? null : value.wire();
    }

    private static String stopReason(AiStopReason reason) {
        return reason == null ? null : reason.name().toLowerCase();
    }

    /** Los enumerados de dominio no conocen Wire: su valor en el JSON es el nombre en minúsculas. */
    private static String lower(Enum<?> value) {
        return value == null ? null : value.name().toLowerCase();
    }

    private static Map<String, Object> tokens(TokenUsage usage) {
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("entrada", usage.input());
        t.put("cache_lectura", usage.cacheRead());
        t.put("cache_escritura", usage.cacheWrite());
        t.put("salida", usage.output());
        t.put("razonamiento", usage.thinking());
        return t;
    }
}
