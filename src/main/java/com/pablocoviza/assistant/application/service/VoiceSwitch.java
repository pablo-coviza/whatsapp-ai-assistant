package com.pablocoviza.assistant.application.service;

import com.pablocoviza.assistant.application.port.out.VoiceSwitchRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Si las notas de voz están encendidas para un negocio (docs/voz/03-diseno.md, 3.14), con una caché de un minuto por
 * negocio: se enciende y se apaga sin desplegar, y el almacén se lee como mucho una vez por minuto y negocio. Sin
 * interruptor vale defaultOn: apagado, o encendido si la voz va para todos (assistant.voice.default-on: cada demo es un
 * negocio aparte y una recién subida nacía sin voz); a un negocio se le apaga entonces con su interruptor a false. Si
 * el almacén falla, vale la última lectura buena; si no hay ninguna, apagado también con la voz para todos: no se sabe
 * si ese negocio la tenía apagada.
 *
 * <p>La atención lo pregunta una sola vez por mensaje: ese valor decide a la vez si el mensaje_recibido de un audio va
 * sin seudónimo y si el audio se transcribe.
 */
public class VoiceSwitch {

    static final Duration TTL = Duration.ofMinutes(1);
    /** Los ids son de negocios dados de alta y de perfiles de demo: el tope es por si acaso. */
    private static final int MAX_ENTRIES = 1_000;
    private static final Logger log = LoggerFactory.getLogger(VoiceSwitch.class);

    private final VoiceSwitchRepository repository;
    private final Clock clock;
    private final boolean defaultOn;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    private record Cached(boolean on, Instant until) {
    }

    /** Sin interruptor, apagado. */
    public VoiceSwitch(VoiceSwitchRepository repository, Clock clock) {
        this(repository, clock, false);
    }

    public VoiceSwitch(VoiceSwitchRepository repository, Clock clock, boolean defaultOn) {
        this.repository = repository;
        this.clock = clock;
        this.defaultOn = defaultOn;
    }

    public boolean on(BusinessId business) {
        Instant now = clock.instant();
        Cached cached = cache.get(business.value());
        if (cached != null && cached.until().isAfter(now)) {
            return cached.on();
        }
        boolean on;
        try {
            on = repository.voiceEnabled(business).orElse(defaultOn);
        } catch (RuntimeException e) {
            // La última buena, o apagado; y no se reintenta hasta dentro de un minuto.
            on = cached != null && cached.on();
            log.warn("No se pudo leer el interruptor de voz de {}: se sigue {}: {}", business.value(),
                    on ? "encendido" : "apagado", SafeErrors.describe(e));
        }
        if (cache.size() >= MAX_ENTRIES) {
            cache.clear();
        }
        cache.put(business.value(), new Cached(on, now.plus(TTL)));
        return on;
    }
}
