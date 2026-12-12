package com.pablocoviza.assistant.infrastructure.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.logging.structured.StructuredLogFormatter;
import org.springframework.core.env.Environment;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Una línea JSON por log, con los campos que entiende Cloud Logging: severity,
 * time, message y la traza en logging.googleapis.com/trace. Las líneas del
 * logger asistente.eventos ya son JSON: sus campos van al primer nivel, para
 * que las métricas basadas en logs y BigQuery los lean como jsonPayload.evento,
 * jsonPayload.negocio... Se activa con el perfil gcp (application-gcp.yml).
 */
public class CloudLoggingFormatter implements StructuredLogFormatter<ILoggingEvent> {

    static final String EVENTS_LOGGER = "asistente.eventos";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<LinkedHashMap<String, Object>> MAP = new TypeReference<>() {
    };

    private final String project;

    public CloudLoggingFormatter(Environment environment) {
        this(environment.getProperty("GCP_PROJECT"));
    }

    CloudLoggingFormatter(String project) {
        this.project = project == null || project.isBlank() ? null : project;
    }

    @Override
    public String format(ILoggingEvent event) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("severity", severity(event.getLevel()));
        line.put("time", Instant.ofEpochMilli(event.getTimeStamp()).toString());
        line.put("logger", event.getLoggerName());
        Map<String, Object> eventFields = EVENTS_LOGGER.equals(event.getLoggerName()) ? eventFields(event) : null;
        if (eventFields != null) {
            line.put("message", "evento " + eventFields.get("evento"));
            line.putAll(eventFields);
        } else {
            line.put("message", event.getFormattedMessage());
        }
        if (event.getThrowableProxy() != null) {
            line.put("stack_trace", ThrowableProxyUtil.asString(event.getThrowableProxy()));
        }
        Map<String, String> mdc = event.getMDCPropertyMap();
        String traceId = mdc == null ? null : mdc.get(TraceContext.TRACE_ID);
        if (traceId != null && project != null) {
            line.put("logging.googleapis.com/trace", "projects/" + project + "/traces/" + traceId);
            String spanId = mdc.get(TraceContext.SPAN_ID);
            if (spanId != null) {
                line.put("logging.googleapis.com/spanId", spanId);
            }
        }
        return JSON.writeValueAsString(line) + "\n";
    }

    private static Map<String, Object> eventFields(ILoggingEvent event) {
        try {
            return JSON.readValue(event.getFormattedMessage(), MAP);
        } catch (JacksonException e) {
            return null;
        }
    }

    private static String severity(Level level) {
        return switch (level.toInt()) {
            case Level.ERROR_INT -> "ERROR";
            case Level.WARN_INT -> "WARNING";
            case Level.INFO_INT -> "INFO";
            default -> "DEBUG";
        };
    }
}
