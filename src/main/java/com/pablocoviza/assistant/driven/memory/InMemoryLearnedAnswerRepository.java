package com.pablocoviza.assistant.driven.memory;

import com.pablocoviza.assistant.application.port.out.LearnedAnswerRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.LearnedAnswer;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryLearnedAnswerRepository implements LearnedAnswerRepository {

    private final Map<String, LearnedAnswer> answers = new ConcurrentHashMap<>();

    @Override
    public List<LearnedAnswer> list(BusinessId business) {
        return answers.entrySet().stream()
                .filter(e -> e.getKey().startsWith(business.value() + "_"))
                .map(Map.Entry::getValue)
                .sorted(Comparator.comparing(LearnedAnswer::at).thenComparing(LearnedAnswer::id))
                .toList();
    }

    @Override
    public void add(BusinessId business, LearnedAnswer answer) {
        answers.put(business.value() + "_" + answer.id(), answer);
    }

    @Override
    public boolean remove(BusinessId business, String id) {
        return answers.remove(business.value() + "_" + id) != null;
    }
}
