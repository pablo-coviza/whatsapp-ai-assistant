package com.pablocoviza.assistant.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Filtros y agrupaciones de infra/modulos/observabilidad/alertas.tf frente al catálogo y a
 * los esquemas de los eventos. Terraform y la API aceptan una etiqueta o un valor mal
 * escritos, y la alerta no saltaría nunca: estas son las que no se pueden probar en staging
 * sin provocar el fallo (IA caída, avisos failed, 131047).
 * <ul>
 *   <li>cada metric.labels.X que se filtra y cada metric.label.X que se agrupa es una
 *       etiqueta de la métrica de esa línea;</li>
 *   <li>cada valor con el que se compara está en la lista cerrada del campo del evento, y cada
 *       expresión regular casa con alguno;</li>
 *   <li>ningún valor que parece un número va entre comillas: one_of da 400 con ellos (visto el
 *       18/10/2026 al aplicar en staging), así que se usa una expresión regular;</li>
 *   <li>nada filtra ni agrupa por negocio ni por contacto.</li>
 * </ul>
 */
class AlertsTest {

    private static final Path ALERTS = Path.of("infra/modulos/observabilidad/alertas.tf");
    private static final Path CATALOG = Path.of("infra/modulos/observabilidad/metricas.json");
    private static final Path SCHEMAS = Path.of("src/main/resources/eventos");
    private static final Pattern METRIC = Pattern.compile("local\\.metrica\\[\"(asistente/[a-z0-9_]+)\"]");
    private static final Pattern FILTER_LABEL = Pattern.compile(
            "metric\\.labels\\.([a-z_]+)(?:!=|=)(?:\\\\\"([^\"\\\\]*)\\\\\"|one_of\\(([^)]*)\\)"
                    + "|monitoring\\.regex\\.full_match\\(\\\\\"([^\"\\\\]*)\\\\\"\\))");
    private static final Pattern GROUP_LABEL = Pattern.compile("metric\\.label\\.([a-z_]+)");
    private static final Pattern QUOTED = Pattern.compile("\\\\\"([^\"\\\\]*)\\\\\"");
    private static final Pattern NUMERIC_LITERAL = Pattern.compile("(?:=|\\(|, )\\\\\"-?[0-9.]+\\\\\"");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void cadaEtiquetaYValorDeLasAlertasExisten() throws IOException {
        Map<String, JsonNode> metrics = new HashMap<>();
        for (JsonNode metric : JSON.readTree(Files.readString(CATALOG)).path("metricas")) {
            metrics.put(metric.path("nombre").asString(), metric);
        }
        List<String> problems = new ArrayList<>();
        int checked = 0;
        String current = null;
        int number = 0;
        for (String line : Files.readAllLines(ALERTS)) {
            number++;
            if (line.contains("negocio") || line.contains("contacto")) {
                if (line.contains("filter") || line.contains("group_by_fields")) {
                    problems.add(number + ": filtra o agrupa por negocio o contacto");
                }
            }
            Matcher metric = METRIC.matcher(line);
            if (metric.find()) {
                current = metric.group(1);
            }
            if (line.contains("resource \"google_monitoring_alert_policy\"")) {
                current = null;
            }
            boolean isFilter = line.trim().startsWith("filter") || line.trim().startsWith("denominator_filter");
            boolean isGroup = line.trim().startsWith("group_by_fields");
            if (!isFilter && !isGroup) {
                continue;
            }
            if (isFilter && NUMERIC_LITERAL.matcher(line).find()) {
                problems.add(number + ": compara con un número entre comillas; usa monitoring.regex.full_match");
            }
            Matcher labels = (isFilter ? FILTER_LABEL : GROUP_LABEL).matcher(line);
            while (labels.find()) {
                checked++;
                JsonNode definition = current == null ? null : metrics.get(current);
                if (definition == null) {
                    problems.add(number + ": etiqueta " + labels.group(1) + " sin métrica propia en la línea");
                    continue;
                }
                String label = labels.group(1);
                if (!contains(definition.path("etiquetas"), label)) {
                    problems.add(number + ": " + current + " no tiene la etiqueta " + label);
                    continue;
                }
                if (!isFilter) {
                    continue;
                }
                JsonNode field = schema(definition).path("properties").path(label);
                if (labels.group(4) != null) {
                    if (!matchesSome(field, labels.group(4))) {
                        problems.add(number + ": " + current + "{" + label + "} no casa con ningún valor: " + labels.group(4));
                    }
                    continue;
                }
                List<String> values = new ArrayList<>();
                if (labels.group(2) != null) {
                    values.add(labels.group(2));
                } else {
                    Matcher quoted = QUOTED.matcher(labels.group(3));
                    while (quoted.find()) {
                        values.add(quoted.group(1));
                    }
                }
                for (String value : values) {
                    if (!allowed(field, value)) {
                        problems.add(number + ": " + current + "{" + label + "} no admite el valor " + value);
                    }
                }
            }
        }

        assertThat(checked).as("etiquetas comprobadas").isGreaterThanOrEqualTo(10);
        assertThat(problems).isEmpty();
    }

    private static JsonNode schema(JsonNode metric) throws IOException {
        Path file = SCHEMAS.resolve(metric.path("evento").asString() + ".v1.schema.json");
        return JSON.readTree(Files.readString(file));
    }

    /** La expresión regular casa con algún valor del enum del campo o de su rango de enteros. */
    private static boolean matchesSome(JsonNode field, String regex) {
        Pattern pattern = Pattern.compile(regex);
        List<String> candidates = new ArrayList<>();
        collect(field, candidates);
        return candidates.stream().anyMatch(value -> pattern.matcher(value).matches());
    }

    private static void collect(JsonNode field, List<String> candidates) {
        field.path("enum").forEach(value -> candidates.add(value.asString()));
        field.path("anyOf").forEach(option -> collect(option, candidates));
        if (field.path("type").asString().equals("integer") && field.has("minimum") && field.has("maximum")) {
            for (long n = field.path("minimum").asLong(); n <= field.path("maximum").asLong(); n++) {
                candidates.add(Long.toString(n));
            }
        }
    }

    /** El valor está en el enum del campo, o es un entero dentro de su mínimo y su máximo. */
    private static boolean allowed(JsonNode field, String value) {
        if (field.has("enum")) {
            return contains(field.path("enum"), value);
        }
        if (field.has("anyOf")) {
            for (JsonNode option : field.path("anyOf")) {
                if (allowed(option, value)) {
                    return true;
                }
            }
            return false;
        }
        if (field.path("type").asString().equals("integer") && value.matches("[0-9]+")) {
            long number = Long.parseLong(value);
            return (!field.has("minimum") || number >= field.path("minimum").asLong())
                    && (!field.has("maximum") || number <= field.path("maximum").asLong());
        }
        return false;
    }

    private static boolean contains(JsonNode values, String value) {
        for (JsonNode candidate : values) {
            if (candidate.asString().equals(value)) {
                return true;
            }
        }
        return false;
    }
}
