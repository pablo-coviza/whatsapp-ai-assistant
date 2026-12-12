package com.pablocoviza.assistant.support;

import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Valida una línea de evento contra el JSON Schema de su evento y versión. */
public final class EventSchemas {

    private static final Path SCHEMAS = Path.of("src/main/resources/eventos");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final SchemaRegistry REGISTRY = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
    private static final Map<String, Schema> CACHE = new ConcurrentHashMap<>();

    private EventSchemas() {
    }

    /** Errores de validación de la línea; vacío si cumple su esquema. */
    public static List<String> errors(String line) {
        JsonNode event = JSON.readTree(line);
        String file = event.path("evento").asString() + ".v" + event.path("schema_version").asInt() + ".schema.json";
        Schema schema = CACHE.computeIfAbsent(file, f -> REGISTRY.getSchema(JSON.readTree(SCHEMAS.resolve(f).toFile())));
        return schema.validate(event).stream().map(Error::getMessage).toList();
    }
}
