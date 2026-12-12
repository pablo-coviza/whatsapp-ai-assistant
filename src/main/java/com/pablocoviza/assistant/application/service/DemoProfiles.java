package com.pablocoviza.assistant.application.service;

import com.pablocoviza.assistant.application.port.out.DemoProfileRepository;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.DemoProfile;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Los negocios de las demos por contacto (docs/demo-por-contacto.md), con la ficha viva de cada perfil en Firestore y
 * una caché de 60 segundos por id y por instancia (como LearnedAnswers): la atención los pide en cada mensaje de un
 * contacto vinculado y no paga una lectura cada vez. Subir un perfil nuevo no necesita despliegue: cada instancia lo ve
 * en un minuto como mucho.
 *
 * <p>Se queda con la última buena: si la versión nueva de un perfil no valida (la misma validación que una ficha al
 * arrancar), sigue sirviendo el negocio de la anterior, o ninguno si no hubo ninguna, y lo apunta en el log una vez por
 * versión, solo con el id y la versión. Lo mismo si Firestore falla al leerlo: sirve la última buena y, sin ella, ninguno
 * durante unos segundos, para no machacar una base que no responde. Un id sin perfil también es «ninguno», y también
 * se recuerda 60 segundos.
 *
 * <p>Un perfil caduca a los profileTtl de su subida (updatedAt, assistant.demo.profile-ttl: decidido por Pablo el
 * 5/11/2026, «cada perfil de demo deja de funcionar a los 30 días de subirlo»): caducado es lo mismo que borrado. Ni se
 * analiza ni deja «última buena», y deja de servirse en el momento justo aunque esté en la caché, también mientras
 * Firestore falla. Subirlo otra vez (demo-prd.sh) renueva updatedAt y vuelve a valer en un minuto como mucho.
 *
 * <p>Los ids los elige quien escribe el código (cualquier contacto puede mandar «DEMO-lo-que-sea»), así que lo que
 * inventan no puede gastar lo de los perfiles de verdad. La caché tiene tope: al llenarse se expulsa una sola entrada,
 * la que menos vale (primero las de ids sin perfil, caducadas antes que vigentes; después las caducadas de perfiles
 * buenos, que guardan la «última buena»; y solo para guardar otro perfil bueno, la más vieja), y un id sin perfil nunca
 * expulsa a un perfil. Y se leen como mucho {@value #MAX_UNKNOWN_LOOKUPS} ids sin perfil conocido por minuto y por
 * instancia: pasado eso, «ninguno» sin leer.
 */
public class DemoProfiles {

    public static final Duration TTL = Duration.ofSeconds(60);
    /** Lo que se recuerda un fallo de lectura cuando no hay última buena: lo justo para no reintentar en cada mensaje. */
    static final Duration FAILURE_TTL = Duration.ofSeconds(10);
    /** Los ids los elige quien escribe el código: la caché tiene tope para que no crezca con códigos inventados. */
    static final int MAX_ENTRIES = 256;
    /** Lecturas por minuto de ids que no tienen un perfil bueno en la caché; los perfiles ya conocidos no cuentan. */
    static final int MAX_UNKNOWN_LOOKUPS = 60;
    private static final Logger log = LoggerFactory.getLogger(DemoProfiles.class);

    private final DemoProfileRepository repository;
    private final Function<DemoProfile, Business> parser;
    private final Duration profileTtl;
    private final Clock clock;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();
    private Instant lookupWindowEnd = Instant.MIN;
    private int unknownLookups;

    /**
     * business: el último negocio bueno de ese id, o vacío. seen: el último perfil leído, bueno o no (si vuelve igual, no
     * se vuelve a analizar ni a avisar).
     */
    private record Cached(Optional<Business> business, DemoProfile seen, Instant until) {
    }

    /** parser: del perfil a su negocio; lanza una excepción si no valida. profileTtl: lo que vale un perfil desde su subida. */
    public DemoProfiles(DemoProfileRepository repository, Function<DemoProfile, Business> parser, Duration profileTtl,
            Clock clock) {
        if (profileTtl.isZero() || profileTtl.isNegative()) {
            throw new IllegalArgumentException("La caducidad de los perfiles de demo tiene que ser positiva");
        }
        this.repository = repository;
        this.parser = parser;
        this.profileTtl = profileTtl;
        this.clock = clock;
    }

    /** El negocio virtual de ese perfil, o vacío si no existe, ha caducado o no hay una versión buena. */
    public Optional<Business> business(String id) {
        Instant now = clock.instant();
        Cached cached = cache.get(id);
        if (cached != null && cached.until().isAfter(now)) {
            return served(cached, now);
        }
        if ((cached == null || cached.business().isEmpty()) && !unknownLookupAllowed(now)) {
            return Optional.empty();
        }
        Optional<DemoProfile> found;
        try {
            found = repository.find(id);
        } catch (RuntimeException e) {
            return readFailed(id, cached, now, e);
        }
        if (found.isEmpty() || found.get().expiredAt(now, profileTtl)) {
            // Caducado es lo mismo que borrado: ni se analiza ni queda la última buena.
            return remember(id, new Cached(Optional.empty(), null, now.plus(TTL)), now);
        }
        DemoProfile profile = found.get();
        if (cached != null && profile.equals(cached.seen())) {
            // Nada ha cambiado desde la última lectura: el mismo resultado, sin volver a analizar ni a avisar.
            return remember(id, new Cached(cached.business(), profile, now.plus(TTL)), now);
        }
        try {
            return remember(id, new Cached(Optional.of(parser.apply(profile)), profile, now.plus(TTL)), now);
        } catch (RuntimeException e) {
            // Sin el mensaje de la excepción ni el contenido de la ficha: solo qué perfil y qué versión.
            log.warn("El perfil de demo {} en su versión {} no valida: se queda con la última buena", id, profile.version());
            // Una última buena que ya había caducado no vuelve: caducado es borrado, también para la versión de antes.
            Optional<Business> lastGood = cached == null ? Optional.empty() : served(cached, now);
            return remember(id, new Cached(lastGood, profile, now.plus(TTL)), now);
        }
    }

    private Optional<Business> readFailed(String id, Cached cached, Instant now, RuntimeException e) {
        if (cached != null && served(cached, now).isPresent()) {
            // Un perfil que existe: su id es de Pablo y puede ir al log.
            log.warn("No se pudo leer el perfil de demo {}, sigue la última buena: {}", id, SafeErrors.describe(e));
            return remember(id, new Cached(cached.business(), cached.seen(), now.plus(TTL)), now);
        }
        // Sin perfil conocido, el id es lo que escribió quien mandó el código (un trozo de su mensaje): no va al log.
        log.warn("No se pudo leer un perfil de demo: {}", SafeErrors.describe(e));
        return remember(id, new Cached(Optional.empty(), cached == null ? null : cached.seen(), now.plus(FAILURE_TTL)), now);
    }

    /**
     * Lo que se sirve de una entrada: su negocio mientras el último perfil leído no haya caducado. Un perfil que caduca
     * estando en la caché deja de servirse en ese momento, sin esperar a la lectura siguiente.
     */
    private Optional<Business> served(Cached entry, Instant now) {
        return entry.business().filter(business -> entry.seen() != null && !entry.seen().expiredAt(now, profileTtl));
    }

    /** Una ventana fija de un minuto: a partir de la lectura número MAX_UNKNOWN_LOOKUPS, ninguna hasta la siguiente. */
    private synchronized boolean unknownLookupAllowed(Instant now) {
        if (!now.isBefore(lookupWindowEnd)) {
            lookupWindowEnd = now.plus(TTL);
            unknownLookups = 0;
        }
        unknownLookups++;
        if (unknownLookups == MAX_UNKNOWN_LOOKUPS + 1) {
            log.warn("Más de {} búsquedas de perfiles de demo sin perfil en un minuto: no se leen más hasta el siguiente",
                    MAX_UNKNOWN_LOOKUPS);
        }
        return unknownLookups <= MAX_UNKNOWN_LOOKUPS;
    }

    private Optional<Business> remember(String id, Cached entry, Instant now) {
        if (cache.size() >= MAX_ENTRIES && !cache.containsKey(id) && !makeRoom(entry)) {
            return served(entry, now); // lleno de perfiles buenos: un id sin perfil no se recuerda
        }
        cache.put(id, entry);
        return served(entry, now);
    }

    /**
     * Expulsa una entrada: la que menos vale, por este orden, y dentro de cada grupo la más vieja. Sin perfil y caducada,
     * sin perfil y vigente, con perfil y caducada, con perfil y vigente. Una entrada sin perfil solo puede ocupar el sitio
     * de otra sin perfil. Falso si no hay a quién expulsar.
     */
    private boolean makeRoom(Cached incoming) {
        Instant now = clock.instant();
        Optional<Map.Entry<String, Cached>> victim = cache.entrySet().stream()
                .filter(e -> incoming.business().isPresent() || e.getValue().business().isEmpty())
                .min(Comparator.comparingInt((Map.Entry<String, Cached> e) -> worth(e.getValue(), now))
                        .thenComparing(e -> e.getValue().until()));
        victim.ifPresent(e -> cache.remove(e.getKey(), e.getValue()));
        return victim.isPresent();
    }

    private static int worth(Cached entry, Instant now) {
        return (entry.business().isPresent() ? 2 : 0) + (entry.until().isAfter(now) ? 1 : 0);
    }

    int cached() {
        return cache.size();
    }
}
