package com.pablocoviza.assistant.infrastructure.logging;

import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.MDC;

/**
 * La traza de la petición en el MDC (traceId, spanId), para que el formato de
 * Cloud Logging la ponga en logging.googleapis.com/trace. Se lee de traceparent
 * (W3C) o de X-Cloud-Trace-Context, los dos que pone Cloud Run. Solo se acepta
 * hexadecimal con la longitud exacta: nada de la cabecera llega al log sin validar.
 */
public final class TraceContext {

    public static final String TRACE_ID = "traceId";
    public static final String SPAN_ID = "spanId";

    private static final Pattern TRACEPARENT = Pattern.compile("^[0-9a-f]{2}-([0-9a-f]{32})-([0-9a-f]{16})-[0-9a-f]{2}$");
    private static final Pattern CLOUD_TRACE = Pattern.compile("^([0-9a-fA-F]{32})(?:/([0-9]{1,20}))?(?:;o=[01])?$");
    private static final String ZERO_TRACE = "0".repeat(32);

    private TraceContext() {
    }

    public record Ids(String traceId, String spanId) {
    }

    /** traceparent primero; si no vale, X-Cloud-Trace-Context. El spanId de este último es decimal y se pasa a hex. */
    public static Optional<Ids> parse(String traceparent, String cloudTraceContext) {
        if (traceparent != null) {
            Matcher m = TRACEPARENT.matcher(traceparent.trim());
            if (m.matches() && !m.group(1).equals(ZERO_TRACE)) {
                return Optional.of(new Ids(m.group(1), m.group(2)));
            }
        }
        if (cloudTraceContext != null) {
            Matcher m = CLOUD_TRACE.matcher(cloudTraceContext.trim());
            if (m.matches() && !m.group(1).equals(ZERO_TRACE)) {
                String span = m.group(2) == null ? null : spanHex(m.group(2));
                return Optional.of(new Ids(m.group(1).toLowerCase(), span));
            }
        }
        return Optional.empty();
    }

    /** Envuelve una tarea para que corra con el MDC del hilo que la crea (los hilos virtuales no lo heredan). */
    public static Runnable propagate(Runnable task) {
        Map<String, String> context = MDC.getCopyOfContextMap();
        return () -> {
            Map<String, String> previous = MDC.getCopyOfContextMap();
            if (context == null) {
                MDC.clear();
            } else {
                MDC.setContextMap(context);
            }
            try {
                task.run();
            } finally {
                if (previous == null) {
                    MDC.clear();
                } else {
                    MDC.setContextMap(previous);
                }
            }
        };
    }

    private static String spanHex(String decimal) {
        try {
            return "%016x".formatted(Long.parseUnsignedLong(decimal));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
