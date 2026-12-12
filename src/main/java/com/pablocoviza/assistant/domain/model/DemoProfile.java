package com.pablocoviza.assistant.domain.model;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * La ficha viva de la demo de un negocio interesado (docs/demo-por-contacto.md): el YAML de config/demos/&lt;id&gt;.yml tal
 * como lo subió el script, con su versión (empieza en 1 y sube con cada subida) y cuándo se subió (updatedAt: cada subida
 * lo renueva, y de ahí se cuenta su caducidad, assistant.demo.profile-ttl). Son datos públicos del negocio, nunca de un
 * cliente. El id es el que lleva el código «DEMO-&lt;id&gt;» y da el negocio virtual «demo-&lt;id&gt;».
 */
public record DemoProfile(String id, long version, String yaml, Instant updatedAt) {

    /** Delante del id de un perfil: el negocio virtual «demo-lola» es el perfil «lola». */
    public static final String BUSINESS_PREFIX = "demo-";
    /** Lo que mide el id de un perfil, tal como se escribe en el código «DEMO-&lt;id&gt;» (letra, y letras, números o guiones). */
    public static final String ID_REGEX = "[a-z][a-z0-9-]{1,34}";
    private static final Pattern ID = Pattern.compile(ID_REGEX);

    public DemoProfile {
        if (!isValidId(id)) {
            throw new IllegalArgumentException("El id de un perfil de demo es una letra minúscula seguida de letras, números"
                    + " y guiones (de 2 a 35 caracteres, sin guiones dobles ni al final)");
        }
        if (version < 1) {
            throw new IllegalArgumentException("La versión de un perfil de demo empieza en 1");
        }
        Objects.requireNonNull(yaml, "yaml");
        if (yaml.isBlank()) {
            throw new IllegalArgumentException("El perfil de demo " + id + " está vacío");
        }
        Objects.requireNonNull(updatedAt, "updatedAt");
    }

    /** Si ya no vale en now: han pasado ttl o más desde que se subió. Caducado, es como si no existiera. */
    public boolean expiredAt(Instant now, Duration ttl) {
        return !now.isBefore(updatedAt.plus(ttl));
    }

    /**
     * Si el texto vale como id de un perfil. Además del patrón, tiene que dar un BusinessId válido con el prefijo
     * (esos no admiten un guion al final ni dos seguidos).
     */
    public static boolean isValidId(String id) {
        return id != null && ID.matcher(id).matches() && !id.endsWith("-") && !id.contains("--");
    }

    /** El negocio virtual de un perfil: «demo-» y su id. */
    public static BusinessId businessIdOf(String id) {
        return new BusinessId(BUSINESS_PREFIX + id);
    }

    public BusinessId businessId() {
        return businessIdOf(id);
    }

    /** Sin el YAML: son datos públicos del negocio, pero no tienen por qué ir a un log. */
    @Override
    public String toString() {
        return "DemoProfile[id=" + id + ", version=" + version + ", updatedAt=" + updatedAt + "]";
    }
}
