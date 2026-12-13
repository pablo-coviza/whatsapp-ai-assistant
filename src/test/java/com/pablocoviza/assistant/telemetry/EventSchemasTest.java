package com.pablocoviza.assistant.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Reglas de los esquemas de eventos v1 (docs/eventos-v1.md):
 * <ul>
 *   <li>cada esquema es JSON Schema 2020-12 y su nombre cuadra con evento y schema_version;</li>
 *   <li>no hay texto libre: todo string lleva enum, const o pattern;</li>
 *   <li>todos los campos son obligatorios (los opcionales, con null) y no se admiten otros;</li>
 *   <li>los ejemplos validan y los casos con datos personales no;</li>
 *   <li>un esquema publicado no cambia: su huella está en huellas.sha256.</li>
 * </ul>
 */
class EventSchemasTest {

    private static final Path SCHEMAS = Path.of("src/main/resources/eventos");
    private static final Path EXAMPLES = Path.of("src/test/resources/eventos/ejemplos");
    private static final Pattern FILE_NAME = Pattern.compile("([a-z_]+)\\.v([0-9]+)\\.schema\\.json");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final SchemaRegistry REGISTRY = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);

    @Test
    void cadaEsquemaCuadraConSuNombreDeFichero() throws IOException {
        Map<String, JsonNode> schemas = schemas();

        assertThat(schemas.keySet()).containsExactlyInAnyOrder(
                "alta.v1.schema.json", "alta.v2.schema.json", "alta.v3.schema.json",
                "atencion.v1.schema.json", "atencion.v2.schema.json", "atencion.v3.schema.json", "atencion.v4.schema.json",
                "atencion.v5.schema.json", "atencion.v6.schema.json", "atencion.v7.schema.json", "atencion.v8.schema.json",
                "atencion.v9.schema.json", "atencion.v10.schema.json", "aviso_negocio.v1.schema.json", "chat_web.v1.schema.json", "chat_web.v2.schema.json",
                "circuito.v1.schema.json",
                "cita.v1.schema.json", "cita.v2.schema.json", "cita.v3.schema.json", "cuota.v1.schema.json", "cuota.v2.schema.json", "ia_intento.v1.schema.json", "medio_fallido.v1.schema.json",
                "mensaje_recibido.v1.schema.json",
                "panel.v1.schema.json", "pausa_negocio.v1.schema.json", "recordatorio.v1.schema.json", "transcripcion.v1.schema.json", "transcripcion.v2.schema.json",
                "webhook.v1.schema.json",
                "whatsapp_cuenta.v1.schema.json", "whatsapp_envio.v1.schema.json",
                "whatsapp_envio.v2.schema.json", "whatsapp_envio.v3.schema.json", "whatsapp_envio.v4.schema.json",
                "whatsapp_envio.v5.schema.json", "whatsapp_envio.v6.schema.json", "whatsapp_envio.v7.schema.json",
                "whatsapp_envio.v8.schema.json", "whatsapp_envio.v9.schema.json", "whatsapp_estado.v1.schema.json");
        schemas.forEach((file, schema) -> {
            Matcher name = FILE_NAME.matcher(file);
            assertThat(name.matches()).as(file).isTrue();
            assertThat(schema.path("$schema").asString()).isEqualTo("https://json-schema.org/draft/2020-12/schema");
            assertThat(schema.at("/properties/evento/const").asString()).as(file).isEqualTo(name.group(1));
            assertThat(schema.at("/properties/schema_version/const").asInt()).as(file).isEqualTo(Integer.parseInt(name.group(2)));
        });
    }

    @Test
    void ningunCampoAdmiteTextoLibre() throws IOException {
        List<String> freeText = new ArrayList<>();
        schemas().forEach((file, schema) -> collectFreeText(file, schema, freeText));

        assertThat(freeText).as("strings sin enum, const ni pattern").isEmpty();
    }

    @Test
    void todosLosCamposSonObligatoriosYNoSeAdmitenOtros() throws IOException {
        List<String> problems = new ArrayList<>();
        schemas().forEach((file, schema) -> collectOpenObjects(file, schema, problems));

        assertThat(problems).isEmpty();
    }

    @Test
    void losEjemplosCumplenSuEsquema() throws IOException {
        Map<String, JsonNode> schemas = schemas();
        for (String file : schemas.keySet()) {
            Path examples = EXAMPLES.resolve(file.replace(".schema.json", ".json"));
            assertThat(examples).as("cada esquema tiene ejemplos").exists();
            Schema schema = REGISTRY.getSchema(schemas.get(file));
            for (JsonNode example : JSON.readTree(examples.toFile())) {
                assertThat(messages(schema.validate(example))).as(file + ": " + example).isEmpty();
            }
        }
    }

    @Test
    void rechazaTextoTelefonosWamidYCamposDeMas() throws IOException {
        Schema schema = REGISTRY.getSchema(schemas().get("atencion.v1.schema.json"));
        ObjectNode valid = (ObjectNode) JSON.readTree(EXAMPLES.resolve("atencion.v1.json").toFile()).get(0);
        assertThat(schema.validate(valid)).isEmpty();

        assertThat(schema.validate(valid.deepCopy().put("texto", "Quiero cita mañana"))).isNotEmpty();
        assertThat(schema.validate(valid.deepCopy().put("contacto", "34600000001"))).isNotEmpty();
        assertThat(schema.validate(valid.deepCopy().put("ref_mensaje", "wamid.HBgLMzQ2MDAwMDAwMDE"))).isNotEmpty();
        assertThat(schema.validate(valid.deepCopy().put("motivo", "el cliente dijo algo raro"))).isNotEmpty();
        assertThat(schema.validate(valid.deepCopy().put("error_clase", "400 Bad Request: {\"to\":\"34600000001\"}"))).isNotEmpty();
        ObjectNode missing = valid.deepCopy();
        missing.remove("latencia_ms");
        assertThat(schema.validate(missing)).as("un campo opcional va con null, no se omite").isNotEmpty();
    }

    /** Para cambiar un evento se crea <evento>.v2.schema.json y se añade su huella; el v1 no se toca. */
    @Test
    void unEsquemaPublicadoNoCambia() throws IOException, NoSuchAlgorithmException {
        Map<String, String> locked = new TreeMap<>();
        for (String line : Files.readAllLines(SCHEMAS.resolve("huellas.sha256"))) {
            String[] parts = line.split("\\s+");
            locked.put(parts[1], parts[0]);
        }
        Map<String, String> actual = new TreeMap<>();
        for (String file : schemas().keySet()) {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(SCHEMAS.resolve(file)));
            actual.put(file, HexFormat.of().formatHex(digest));
        }

        assertThat(actual)
                .as("Un esquema publicado no se cambia: crea la versión siguiente con su schema_version y añade su huella")
                .isEqualTo(locked);
    }

    private static Map<String, JsonNode> schemas() throws IOException {
        try (Stream<Path> files = Files.list(SCHEMAS)) {
            Map<String, JsonNode> result = new TreeMap<>();
            for (Path file : files.filter(f -> f.toString().endsWith(".schema.json")).toList()) {
                result.put(file.getFileName().toString(), JSON.readTree(file.toFile()));
            }
            return result;
        }
    }

    /** Recorre propiedades y ramas anyOf (los campos que admiten null). */
    private static void collectFreeText(String where, JsonNode node, List<String> out) {
        if (node.path("type").asString("").equals("string")
                && !node.has("pattern") && !node.has("enum") && !node.has("const")) {
            out.add(where);
        }
        node.path("anyOf").valueStream().forEach(branch -> collectFreeText(where, branch, out));
        node.path("properties").properties().forEach(e -> collectFreeText(where + "/" + e.getKey(), e.getValue(), out));
    }

    private static void collectOpenObjects(String where, JsonNode node, List<String> out) {
        if (node.has("properties")) {
            if (!node.path("additionalProperties").isBoolean() || node.path("additionalProperties").asBoolean()) {
                out.add(where + ": additionalProperties debe ser false");
            }
            Set<String> properties = node.path("properties").propertyNames().stream().collect(Collectors.toSet());
            Set<String> required = node.path("required").valueStream().map(JsonNode::asString).collect(Collectors.toSet());
            if (!properties.equals(required)) {
                out.add(where + ": required debe listar todos los campos");
            }
            node.path("properties").properties().forEach(e -> collectOpenObjects(where + "/" + e.getKey(), e.getValue(), out));
        }
    }

    private static List<String> messages(List<Error> errors) {
        return errors.stream().map(Error::getMessage).toList();
    }
}
