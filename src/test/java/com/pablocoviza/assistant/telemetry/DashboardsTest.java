package com.pablocoviza.assistant.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Paneles de infra/modulos/observabilidad/paneles, sin llamar a Google:
 * <ul>
 *   <li>cada campo existe en el esquema oficial de Dashboard (documento de descubrimiento
 *       de la API de Monitoring v1, copiado en src/test/resources/monitoring) y cada valor de
 *       lista cerrada es uno de los suyos;</li>
 *   <li>las reglas que el esquema solo dice en la descripción de cada campo: sin color ni
 *       dirección en los umbrales de un XyChart (la API lo rechazó el 18/10/2026), sin eje en
 *       los de un Scorecard, cada tile dentro de las columnas y alineación de al menos 60 s;</li>
 *   <li>en los gráficos SQL, el desglose solo agrega con count (la suma va en la medida): la API
 *       lo acepta, pero el gráfico da error al consultar (visto el 18/10/2026);</li>
 *   <li>ningún campo con su valor por defecto (0, texto vacío o false): la API no los devuelve y
 *       Terraform ve el panel cambiado en cada plan (visto el 18/10/2026);</li>
 *   <li>cada métrica propia que se lee está en metricas.json, y cada etiqueta que se filtra o
 *       agrupa es una de las suyas;</li>
 *   <li>ninguna agrupación por negocio ni por contacto: eso va en SQL, no en Monitoring;</li>
 *   <li>el SQL de Log Analytics solo lee el bucket eventos, sin contacto ni referencias, y sin
 *       filtrar por tiempo, para que mande el selector del panel.</li>
 * </ul>
 */
class DashboardsTest {

    private static final Path PANELS = Path.of("infra/modulos/observabilidad/paneles");
    private static final Path CATALOG = Path.of("infra/modulos/observabilidad/metricas.json");
    private static final Path SCHEMAS = Path.of("src/test/resources/monitoring/dashboard-v1.schemas.json");
    private static final Pattern USER_METRIC = Pattern.compile("metric\\.type=\"logging\\.googleapis\\.com/user/([^\"]+)\"");
    private static final Pattern PLATFORM_METRIC = Pattern.compile("metric\\.type=\"((?!logging\\.googleapis\\.com/user/)[^\"]+)\"");
    private static final Pattern LABEL = Pattern.compile("metric\\.labels?\\.([a-z_]+)");
    private static final Set<String> PLATFORM = Set.of(
            "run.googleapis.com/request_count", "run.googleapis.com/container/instance_count");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void cadaPanelCumpleElEsquemaOficial() throws IOException {
        JsonNode schemas = JSON.readTree(Files.readString(SCHEMAS)).path("schemas");
        List<String> problems = new ArrayList<>();
        for (Path panel : panels()) {
            validate(panel.getFileName().toString(), JSON.readTree(Files.readString(panel)), schemas.path("Dashboard"), schemas, problems);
        }

        assertThat(panels()).hasSize(3);
        assertThat(problems).isEmpty();
    }

    @Test
    void cumpleLasReglasQueElEsquemaSoloDiceEnTexto() throws IOException {
        List<String> problems = new ArrayList<>();
        for (Path panel : panels()) {
            String where = panel.getFileName() + ": ";
            JsonNode dashboard = JSON.readTree(Files.readString(panel));
            JsonNode layout = dashboard.path("mosaicLayout");
            int columns = layout.path("columns").asInt(12);
            for (JsonNode tile : layout.path("tiles")) {
                String title = tile.path("widget").path("title").asString();
                if (tile.path("xPos").asInt(0) + tile.path("width").asInt() > columns) {
                    problems.add(where + title + ": se sale de las " + columns + " columnas");
                }
                for (JsonNode threshold : tile.path("widget").path("xyChart").path("thresholds")) {
                    for (String field : List.of("color", "direction")) {
                        if (threshold.has(field)) {
                            problems.add(where + title + ": umbral de XyChart con " + field);
                        }
                    }
                }
                for (JsonNode threshold : tile.path("widget").path("scorecard").path("thresholds")) {
                    if (threshold.has("targetAxis")) {
                        problems.add(where + title + ": umbral de Scorecard con targetAxis");
                    }
                }
            }
            defaults(where.substring(0, where.length() - 2), dashboard, problems);
            for (JsonNode breakdowns : dashboard.findValues("breakdowns")) {
                for (JsonNode breakdown : breakdowns) {
                    String type = breakdown.path("aggregationFunction").path("type").asString();
                    if (!type.equals("count")) {
                        problems.add(where + "desglose por " + breakdown.path("column").asString() + " con " + type + ", no count");
                    }
                }
            }
            for (JsonNode period : dashboard.findValues("alignmentPeriod")) {
                if (Double.parseDouble(period.asString().replace("s", "")) < 60) {
                    problems.add(where + "alineación de menos de 60 s: " + period.asString());
                }
            }
            for (JsonNode filter : dashboard.findValues("filter")) {
                if (filter.isString() && Pattern.compile("(?:=|\\(|, )\"-?[0-9.]+\"").matcher(filter.asString()).find()) {
                    problems.add(where + "compara con un número entre comillas: " + filter.asString());
                }
            }
        }

        assertThat(problems).isEmpty();
    }

    @Test
    void cadaMetricaYEtiquetaExisten() throws IOException {
        Map<String, Set<String>> catalog = new HashMap<>();
        for (JsonNode metric : JSON.readTree(Files.readString(CATALOG)).path("metricas")) {
            Set<String> labels = new HashSet<>();
            metric.path("etiquetas").forEach(label -> labels.add(label.asString()));
            catalog.put(metric.path("nombre").asString(), labels);
        }
        List<String> problems = new ArrayList<>();
        for (Path panel : panels()) {
            for (JsonNode filter : JSON.readTree(Files.readString(panel)).findValues("timeSeriesFilter")) {
                checkFilter(panel.getFileName() + ": ", filter, catalog, problems);
            }
        }

        assertThat(problems).isEmpty();
    }

    @Test
    void elSqlSoloLeeEventosSinContactoNiFiltroDeTiempo() throws IOException {
        List<String> problems = new ArrayList<>();
        int queries = 0;
        for (Path panel : panels()) {
            for (JsonNode query : JSON.readTree(Files.readString(panel)).findValues("opsAnalyticsQuery")) {
                queries++;
                String sql = query.path("sql").asString();
                String where = panel.getFileName() + ": ";
                if (!sql.contains("FROM\n  `__PROYECTO__.europe-west1.eventos._AllLogs`")) {
                    problems.add(where + "el SQL no lee del bucket eventos del proyecto: " + sql);
                }
                // Con un WHERE sobre timestamp, el selector de tiempo del panel deja de aplicarse.
                if (Pattern.compile("WHERE[\\s\\S]*\\btimestamp\\b").matcher(sql).find()) {
                    problems.add(where + "el SQL filtra por timestamp: " + sql);
                }
                for (String field : List.of("contacto", "ref_mensaje", "ref_salida", "caracteres")) {
                    if (sql.contains(field)) {
                        problems.add(where + "el SQL usa " + field);
                    }
                }
            }
        }

        assertThat(queries).isEqualTo(4);
        assertThat(problems).isEmpty();
    }

    private static void defaults(String path, JsonNode value, List<String> problems) {
        if (value.isObject()) {
            value.properties().forEach(entry -> defaults(path + "." + entry.getKey(), entry.getValue(), problems));
        } else if (value.isArray()) {
            for (int i = 0; i < value.size(); i++) {
                defaults(path + "[" + i + "]", value.get(i), problems);
            }
        } else if ((value.isNumber() && value.asDouble() == 0) || (value.isString() && value.asString().isEmpty())
                || (value.isBoolean() && !value.asBoolean())) {
            problems.add(path + ": valor por defecto que la API no devuelve; quítalo");
        }
    }

    private static void checkFilter(String where, JsonNode filter, Map<String, Set<String>> catalog, List<String> problems) {
        String text = filter.path("filter").asString();
        List<String> used = new ArrayList<>();
        filter.path("aggregation").path("groupByFields").forEach(field -> used.add(field.asString()));
        used.add(text);
        Matcher user = USER_METRIC.matcher(text);
        if (user.find()) {
            Set<String> labels = catalog.get(user.group(1));
            if (labels == null) {
                problems.add(where + "métrica que no está en metricas.json: " + user.group(1));
                return;
            }
            for (String piece : used) {
                Matcher label = LABEL.matcher(piece);
                while (label.find()) {
                    if (!labels.contains(label.group(1))) {
                        problems.add(where + user.group(1) + " no tiene la etiqueta " + label.group(1));
                    }
                }
            }
        } else {
            Matcher platform = PLATFORM_METRIC.matcher(text);
            if (!platform.find() || !PLATFORM.contains(platform.group(1))) {
                problems.add(where + "métrica de plataforma no prevista: " + text);
            }
        }
        for (String piece : used) {
            if (piece.contains("negocio") || piece.contains("contacto")) {
                problems.add(where + "agrupa o filtra por negocio o contacto: " + piece);
            }
        }
    }

    /** Recorre el JSON a la vez que el esquema: campos que existen, tipos y listas cerradas. */
    private static void validate(String path, JsonNode value, JsonNode schema, JsonNode schemas, List<String> problems) {
        if (schema.has("$ref")) {
            validate(path, value, schemas.path(schema.path("$ref").asString()), schemas, problems);
            return;
        }
        switch (schema.path("type").asString()) {
            case "object" -> {
                if (!value.isObject()) {
                    problems.add(path + ": debe ser un objeto");
                    return;
                }
                JsonNode properties = schema.path("properties");
                JsonNode additional = schema.path("additionalProperties");
                value.properties().forEach(entry -> {
                    JsonNode child = properties.path(entry.getKey());
                    if (child.isMissingNode() && additional.isMissingNode()) {
                        problems.add(path + "." + entry.getKey() + ": campo que no existe en el esquema");
                    } else {
                        validate(path + "." + entry.getKey(), entry.getValue(), child.isMissingNode() ? additional : child, schemas, problems);
                    }
                });
            }
            case "array" -> {
                if (!value.isArray()) {
                    problems.add(path + ": debe ser una lista");
                    return;
                }
                for (int i = 0; i < value.size(); i++) {
                    validate(path + "[" + i + "]", value.get(i), schema.path("items"), schemas, problems);
                }
            }
            case "string" -> {
                // Duraciones y enteros de 64 bits viajan como texto en la API.
                if (!value.isString()) {
                    problems.add(path + ": debe ser texto");
                } else if (schema.has("enum") && !contains(schema.path("enum"), value.asString())) {
                    problems.add(path + ": valor no admitido " + value.asString());
                }
            }
            case "integer" -> {
                if (!value.isIntegralNumber()) {
                    problems.add(path + ": debe ser un entero");
                }
            }
            case "number" -> {
                if (!value.isNumber()) {
                    problems.add(path + ": debe ser un número");
                }
            }
            case "boolean" -> {
                if (!value.isBoolean()) {
                    problems.add(path + ": debe ser verdadero o falso");
                }
            }
            default -> problems.add(path + ": tipo de esquema desconocido " + schema);
        }
    }

    private static boolean contains(JsonNode values, String value) {
        for (JsonNode candidate : values) {
            if (candidate.asString().equals(value)) {
                return true;
            }
        }
        return false;
    }

    private static List<Path> panels() throws IOException {
        try (Stream<Path> files = Files.list(PANELS)) {
            return files.filter(p -> p.toString().endsWith(".json")).sorted().toList();
        }
    }
}
