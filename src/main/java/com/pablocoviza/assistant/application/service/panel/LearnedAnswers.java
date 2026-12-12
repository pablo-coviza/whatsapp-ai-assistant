package com.pablocoviza.assistant.application.service.panel;

import com.pablocoviza.assistant.application.port.out.LearnedAnswerRepository;
import com.pablocoviza.assistant.application.service.SafeErrors;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.LearnedAnswer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Las respuestas aprendidas de cada negocio, con caché de 60 segundos por instancia (docs/panel-negocio.md, 5): la
 * atención las lee en cada mensaje y no paga una lectura de Firestore cada vez. Escribir desde el panel vacía la
 * caché de esa instancia; las demás las ven en un minuto como mucho.
 */
public class LearnedAnswers {

    public static final Duration TTL = Duration.ofSeconds(60);
    private static final Logger log = LoggerFactory.getLogger(LearnedAnswers.class);

    private final LearnedAnswerRepository repository;
    private final Clock clock;
    private final Map<BusinessId, Cached> cache = new ConcurrentHashMap<>();

    private record Cached(List<LearnedAnswer> answers, Instant until) {
    }

    public LearnedAnswers(LearnedAnswerRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    public List<LearnedAnswer> list(BusinessId business) {
        Instant now = clock.instant();
        Cached cached = cache.get(business);
        if (cached != null && cached.until().isAfter(now)) {
            return cached.answers();
        }
        List<LearnedAnswer> fresh = List.copyOf(repository.list(business));
        cache.put(business, new Cached(fresh, now.plus(TTL)));
        return fresh;
    }

    /** Para la atención: si fallan, se contesta sin ellas; nunca tumba la atención. */
    public List<LearnedAnswer> listOrEmpty(BusinessId business) {
        try {
            return list(business);
        } catch (RuntimeException e) {
            log.warn("No se pudieron leer las respuestas aprendidas: {}", SafeErrors.describe(e));
            return List.of();
        }
    }

    public void add(BusinessId business, LearnedAnswer answer) {
        repository.add(business, answer);
        cache.remove(business);
    }

    public boolean remove(BusinessId business, String id) {
        boolean removed = repository.remove(business, id);
        cache.remove(business);
        return removed;
    }
}
