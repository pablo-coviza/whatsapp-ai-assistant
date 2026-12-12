package com.pablocoviza.assistant.application.service;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.regex.Pattern;

/** Ids aleatorios para documentos (consultas pendientes, bloqueos, respuestas aprendidas): 16 caracteres en base64url. */
public final class RandomId {

    public static final Pattern SHAPE = Pattern.compile("[A-Za-z0-9_-]{8,64}");
    private static final SecureRandom RANDOM = new SecureRandom();

    private RandomId() {
    }

    public static String next() {
        byte[] bytes = new byte[12];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static boolean valid(String id) {
        return id != null && SHAPE.matcher(id).matches();
    }
}
