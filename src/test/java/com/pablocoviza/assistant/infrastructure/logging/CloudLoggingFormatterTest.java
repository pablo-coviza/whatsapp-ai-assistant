package com.pablocoviza.assistant.infrastructure.logging;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.LoggingEvent;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.logging.structured.StructuredLogFormatter;
import org.springframework.boot.logging.structured.StructuredLogFormatterFactory;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class CloudLoggingFormatterTest {

    private static final String TRACE = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final LoggerContext context = new LoggerContext();

    @Test
    void ponSeveridadMensajeYLaTrazaQueEntiendeCloudLogging() {
        String line = new CloudLoggingFormatter("mi-proyecto").format(
                event("com.pablocoviza.Algo", Level.WARN, "Webhook rechazado: firma no válida", null,
                        Map.of(TraceContext.TRACE_ID, TRACE, TraceContext.SPAN_ID, "00f067aa0ba902b7")));

        assertThat(line).endsWith("\n").doesNotContain("\n{");
        JsonNode json = JSON.readTree(line);
        assertThat(json.path("severity").asString()).isEqualTo("WARNING");
        assertThat(json.path("message").asString()).isEqualTo("Webhook rechazado: firma no válida");
        assertThat(json.path("logger").asString()).isEqualTo("com.pablocoviza.Algo");
        assertThat(json.path("logging.googleapis.com/trace").asString()).isEqualTo("projects/mi-proyecto/traces/" + TRACE);
        assertThat(json.path("logging.googleapis.com/spanId").asString()).isEqualTo("00f067aa0ba902b7");
        assertThat(json.path("time").asString()).matches("\\d{4}-\\d{2}-\\d{2}T.*Z");
    }

    @Test
    void losEventosV1VanComoCamposDePrimerNivel() {
        String event = "{\"evento\":\"atencion\",\"schema_version\":1,\"negocio\":\"estudio-nora\",\"latencia_ms\":3920}";

        JsonNode json = JSON.readTree(new CloudLoggingFormatter("p").format(
                event(CloudLoggingFormatter.EVENTS_LOGGER, Level.INFO, event, null, Map.of())));

        assertThat(json.path("evento").asString()).isEqualTo("atencion");
        assertThat(json.path("negocio").asString()).isEqualTo("estudio-nora");
        assertThat(json.path("latencia_ms").asInt()).isEqualTo(3920);
        assertThat(json.path("message").asString()).isEqualTo("evento atencion");
        assertThat(json.path("severity").asString()).isEqualTo("INFO");
        assertThat(json.has("logging.googleapis.com/trace")).isFalse();
    }

    @Test
    void sinProyectoNoPoneLaTrazaYConExcepcionAnadeLaPila() {
        JsonNode json = JSON.readTree(new CloudLoggingFormatter((String) null).format(
                event("x", Level.ERROR, "fallo", new IllegalStateException(), Map.of(TraceContext.TRACE_ID, TRACE))));

        assertThat(json.path("severity").asString()).isEqualTo("ERROR");
        assertThat(json.has("logging.googleapis.com/trace")).isFalse();
        assertThat(json.path("stack_trace").asString()).contains("java.lang.IllegalStateException");
    }

    @Test
    void springBootLoCreaPorSuNombreDeClaseComoEnCloudRun() {
        MockEnvironment environment = new MockEnvironment().withProperty("GCP_PROJECT", "proyecto-real");
        StructuredLogFormatter<ILoggingEvent> formatter = new StructuredLogFormatterFactory<>(ILoggingEvent.class,
                environment, parameters -> { }, formatters -> { }).get(CloudLoggingFormatter.class.getName());

        JsonNode json = JSON.readTree(formatter.format(event("x", Level.INFO, "hola", null, Map.of(TraceContext.TRACE_ID, TRACE))));

        assertThat(json.path("logging.googleapis.com/trace").asString()).isEqualTo("projects/proyecto-real/traces/" + TRACE);
    }

    private ILoggingEvent event(String loggerName, Level level, String message, Throwable error, Map<String, String> mdc) {
        Logger logger = context.getLogger(loggerName);
        LoggingEvent event = new LoggingEvent(Logger.class.getName(), logger, level, message, error, null);
        event.setMDCPropertyMap(mdc);
        return event;
    }
}
