package com.pablocoviza.assistant.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Catálogo de métricas basadas en logs (infra/modulos/observabilidad/metricas.json)
 * frente a los esquemas de eventos v1:
 * <ul>
 *   <li>cada métrica lee un evento que existe y campos que existen;</li>
 *   <li>las etiquetas solo salen de listas cerradas: nunca negocio, contacto ni referencias;</li>
 *   <li>el peor caso de bytes al mes cabe en el presupuesto (arquitectura 6.4).</li>
 * </ul>
 * El peor caso supone que cada combinación de etiquetas escribe un punto por minuto,
 * con 8 bytes por punto escalar y 80 por punto de distribución (página de precios de Google Cloud
 * Observability, comprobada el 17/10/2026). Los puntos a cero también se escriben y se cobran.
 */
class LogMetricsCatalogTest {

    private static final Path CATALOG = Path.of("infra/modulos/observabilidad/metricas.json");
    private static final Path SCHEMAS = Path.of("src/main/resources/eventos");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final long POINTS_PER_MONTH = 60L * 24 * 30;
    private static final int SCALAR_BYTES = 8;
    private static final int DISTRIBUTION_BYTES = 80;

    @Test
    void cadaMetricaLeeUnEventoYCamposQueExisten() throws Exception {
        List<String> problems = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (JsonNode metric : catalog().path("metricas")) {
            String name = metric.path("nombre").asString();
            if (!name.matches("asistente/[a-z0-9_]+") || !names.add(name)) {
                problems.add(name + ": nombre inválido o repetido");
            }
            if (metric.path("descripcion").asString().isBlank()) {
                problems.add(name + ": sin descripción");
            }
            JsonNode schema = schema(metric);
            if (schema == null) {
                problems.add(name + ": no existe el evento " + metric.path("evento").asString());
                continue;
            }
            Stream.of("solo", "excluir", "sin").flatMap(key -> metric.path(key).properties().stream()).forEach(only -> {
                JsonNode field = field(schema, only.getKey());
                // Un campo de sí o no se filtra con «true» o «false»: Cloud Logging convierte el valor al tipo del campo.
                boolean allowed = only.getValue().isIntegralNumber()
                        ? integer(field)
                        : "boolean".equals(field.path("type").asString())
                                ? Set.of("true", "false").contains(only.getValue().asString())
                                : enumValues(field).contains(only.getValue().asString());
                if (field.isMissingNode() || !allowed) {
                    problems.add(name + ": filtro " + only.getKey() + "=" + only.getValue().asString() + " fuera del esquema");
                }
            });
            if (metric.has("valor") && !numeric(field(schema, metric.path("valor").asString()))) {
                problems.add(name + ": el valor " + metric.path("valor").asString() + " no es numérico");
            }
        }

        assertThat(problems).isEmpty();
    }

    @Test
    void lasEtiquetasSoloSalenDeListasCerradas() throws Exception {
        List<String> open = new ArrayList<>();
        for (JsonNode metric : catalog().path("metricas")) {
            JsonNode schema = schema(metric);
            for (JsonNode label : metric.path("etiquetas")) {
                if (values(field(schema, label.asString())) < 0) {
                    open.add(metric.path("nombre").asString() + "{" + label.asString() + "}");
                }
            }
        }

        assertThat(open).as("etiquetas sin lista cerrada").isEmpty();
    }

    @Test
    void elPeorCasoCabeEnElPresupuesto() throws Exception {
        JsonNode catalog = catalog();
        long bytes = 0;
        for (JsonNode metric : catalog.path("metricas")) {
            long series = 1;
            for (JsonNode label : metric.path("etiquetas")) {
                series *= values(field(schema(metric), label.asString()));
            }
            bytes += series * POINTS_PER_MONTH * (metric.has("valor") ? DISTRIBUTION_BYTES : SCALAR_BYTES);
        }
        double mib = bytes / (1024.0 * 1024.0);

        assertThat(mib).as("MiB al mes en el peor caso").isLessThanOrEqualTo(catalog.path("presupuesto_mib_mes").asDouble());
        assertThat(catalog.path("presupuesto_mib_mes").asInt()).as("criterio de salida de la fase 1").isLessThanOrEqualTo(100);
    }

    @Test
    void lasDistribucionesTienenLimitesCrecientesYElSloSusBuckets() throws Exception {
        List<String> problems = new ArrayList<>();
        JsonNode slo = null;
        for (JsonNode metric : catalog().path("metricas")) {
            if (!metric.has("valor")) {
                continue;
            }
            JsonNode bounds = metric.path("limites");
            if (bounds.isEmpty()) {
                problems.add(metric.path("nombre").asString() + ": sin límites");
            }
            for (int i = 1; i < bounds.size(); i++) {
                if (bounds.get(i).asDouble() <= bounds.get(i - 1).asDouble()) {
                    problems.add(metric.path("nombre").asString() + ": límites no crecientes");
                }
            }
            if (metric.path("nombre").asString().equals("asistente/atencion_latencia")) {
                slo = bounds;
            }
        }

        assertThat(problems).isEmpty();
        assertThat(slo).isNotNull();
        assertThat(slo.valueStream().map(JsonNode::asInt).toList()).containsExactly(3000, 10000, 15000, 60000);
    }

    private static JsonNode catalog() throws Exception {
        return JSON.readTree(Files.readString(CATALOG));
    }

    /**
     * El esquema más nuevo del evento: una métrica lee las líneas de todas sus versiones (el filtro es por
     * evento), así que sus etiquetas pueden tomar los valores de la última. Los campos que ya existían
     * no cambian de una versión a otra (cada esquema nuevo solo añade valores a los anteriores).
     */
    private static JsonNode schema(JsonNode metric) throws Exception {
        Path latest = null;
        for (int version = 1; Files.exists(SCHEMAS.resolve(metric.path("evento").asString() + ".v" + version + ".schema.json")); version++) {
            latest = SCHEMAS.resolve(metric.path("evento").asString() + ".v" + version + ".schema.json");
        }
        return latest == null ? null : JSON.readTree(Files.readString(latest));
    }

    /** Campo del esquema por su ruta con puntos (tokens.entrada). */
    private static JsonNode field(JsonNode schema, String path) {
        JsonNode node = schema;
        for (String part : path.split("\\.")) {
            node = node.path("properties").path(part);
        }
        return node;
    }

    /** Valores distintos que puede tomar una etiqueta, null incluido; -1 si la lista no es cerrada. */
    private static long values(JsonNode field) {
        if (field.has("enum")) {
            return field.path("enum").size();
        }
        if (field.has("anyOf")) {
            long total = 0;
            for (JsonNode option : field.path("anyOf")) {
                long count = values(option);
                if (count < 0) {
                    return -1;
                }
                total += count;
            }
            return total;
        }
        return switch (field.path("type").asString()) {
            case "null" -> 1;
            case "boolean" -> 2;
            case "integer" -> field.has("minimum") && field.has("maximum")
                    && field.path("maximum").asLong() - field.path("minimum").asLong() < 10
                    ? field.path("maximum").asLong() - field.path("minimum").asLong() + 1
                    : -1;
            default -> -1;
        };
    }

    private static Set<String> enumValues(JsonNode field) {
        Set<String> values = new HashSet<>();
        field.path("enum").forEach(value -> values.add(value.asString()));
        return values;
    }

    /** Campo entero (con null o sin él): admite filtrar por un código concreto. */
    private static boolean integer(JsonNode field) {
        if (field.path("type").asString().equals("integer")) {
            return true;
        }
        for (JsonNode option : field.path("anyOf")) {
            if (option.path("type").asString().equals("integer")) {
                return true;
            }
        }
        return false;
    }

    private static boolean numeric(JsonNode field) {
        String type = field.path("type").asString();
        if (type.equals("integer") || type.equals("number")) {
            return true;
        }
        boolean number = false;
        for (JsonNode option : field.path("anyOf")) {
            String optionType = option.path("type").asString();
            if (optionType.equals("integer") || optionType.equals("number")) {
                number = true;
            } else if (!optionType.equals("null")) {
                return false;
            }
        }
        return number;
    }
}
