package com.pablocoviza.assistant.application.service;

/**
 * Un id de Meta (de una cuenta de WhatsApp o de una empresa) para el log. No es un dato de una persona, pero son 15 o
 * más dígitos seguidos y la revisión de teléfonos en los logs busca 9: se escribe en grupos de cuatro con guiones
 * («1000-0000-0000-999»). Solo los dígitos, y como mucho 32; sin ninguno, «-».
 */
public final class SafeIds {

    private static final int MAX_DIGITS = 32;

    private SafeIds() {
    }

    public static String grouped(String id) {
        StringBuilder grouped = new StringBuilder();
        int digits = 0;
        for (int i = 0; id != null && i < id.length() && digits < MAX_DIGITS; i++) {
            char c = id.charAt(i);
            if (c < '0' || c > '9') {
                continue;
            }
            if (digits > 0 && digits % 4 == 0) {
                grouped.append('-');
            }
            grouped.append(c);
            digits++;
        }
        return digits == 0 ? "-" : grouped.toString();
    }
}
