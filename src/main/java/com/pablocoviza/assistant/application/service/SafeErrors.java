package com.pablocoviza.assistant.application.service;

/**
 * Describe una excepción para el log sin sus mensajes: los de los SDK y
 * clientes HTTP pueden traer el cuerpo de la respuesta, con teléfonos o texto.
 * Queda la cadena de clases y dónde saltó la primera.
 */
public final class SafeErrors {

    private static final int MAX_CAUSES = 8;

    private SafeErrors() {
    }

    public static String describe(Throwable error) {
        StringBuilder chain = new StringBuilder();
        int depth = 0;
        for (Throwable t = error; t != null && depth < MAX_CAUSES; t = t.getCause(), depth++) {
            if (!chain.isEmpty()) {
                chain.append(" <- ");
            }
            chain.append(t.getClass().getName());
        }
        StackTraceElement[] stack = error.getStackTrace();
        if (stack.length > 0) {
            chain.append(" at ").append(stack[0]);
        }
        return chain.toString();
    }
}
