package com.pablocoviza.assistant.domain.model;

import java.time.Instant;
import java.util.Objects;

/**
 * Lo que el negocio contestó a una pregunta que el asistente no sabía, guardado para la siguiente vez
 * (docs/panel-negocio.md): la pregunta resumida por el negocio y su respuesta. Es ficha del negocio, no texto de un
 * cliente: no caduca y la IA la lee como parte de sus instrucciones.
 */
public record LearnedAnswer(String id, String question, String answer, Instant at) {

    public static final int MAX_CHARS = 300;

    public LearnedAnswer {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(question, "question");
        Objects.requireNonNull(answer, "answer");
        Objects.requireNonNull(at, "at");
        question = question.strip();
        answer = answer.strip();
        if (question.isEmpty() || question.length() > MAX_CHARS || answer.isEmpty() || answer.length() > MAX_CHARS) {
            throw new IllegalArgumentException("La pregunta y la respuesta aprendidas tienen de 1 a 300 caracteres");
        }
    }
}
