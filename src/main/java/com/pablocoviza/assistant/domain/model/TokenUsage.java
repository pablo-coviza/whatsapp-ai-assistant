package com.pablocoviza.assistant.domain.model;

/**
 * Tokens de una llamada, por cómo se cobran. input no incluye la caché.
 * thinking es el razonamiento que el proveedor cuenta aparte (Gemini) y se
 * cobra como salida; en Claude ya va dentro de output.
 */
public record TokenUsage(long input, long cacheRead, long cacheWrite, long output, long thinking) {

    public TokenUsage {
        if (input < 0 || cacheRead < 0 || cacheWrite < 0 || output < 0 || thinking < 0) {
            throw new IllegalArgumentException("Tokens negativos");
        }
    }

    public static TokenUsage of(long input, long output) {
        return new TokenUsage(input, 0, 0, output, 0);
    }
}
