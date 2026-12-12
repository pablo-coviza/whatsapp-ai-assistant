package com.pablocoviza.assistant.driven.memory;

import com.pablocoviza.assistant.application.port.out.PendingQuestionRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.PendingQuestion;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryPendingQuestionRepository implements PendingQuestionRepository {

    private final Map<String, PendingQuestion> questions = new ConcurrentHashMap<>();

    @Override
    public void create(PendingQuestion question) {
        questions.putIfAbsent(question.id(), question);
    }

    @Override
    public List<PendingQuestion> pending(BusinessId business) {
        return questions.values().stream()
                .filter(q -> q.business().equals(business) && q.status() == PendingQuestion.Status.PENDIENTE)
                .sorted(Comparator.comparing(PendingQuestion::askedAt).thenComparing(PendingQuestion::id))
                .toList();
    }

    @Override
    public Optional<PendingQuestion> find(BusinessId business, String id) {
        return Optional.ofNullable(questions.get(id)).filter(q -> q.business().equals(business));
    }

    @Override
    public void update(PendingQuestion question) {
        questions.computeIfPresent(question.id(), (id, current) -> current.business().equals(question.business()) ? question : current);
    }
}
