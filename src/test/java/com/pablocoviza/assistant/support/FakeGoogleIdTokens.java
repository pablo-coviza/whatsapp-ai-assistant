package com.pablocoviza.assistant.support;

import com.pablocoviza.assistant.application.port.out.GoogleIdTokens;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Id tokens de Google de pruebas: devuelve siempre el mismo y guarda las audiencias que le han pedido. */
public class FakeGoogleIdTokens implements GoogleIdTokens {

    public static final String TOKEN = "token-de-google-de-prueba";

    private final List<String> audiences = new CopyOnWriteArrayList<>();

    @Override
    public String idToken(String audience) {
        audiences.add(audience);
        return TOKEN;
    }

    /** Las audiencias pedidas, en orden. */
    public List<String> audiences() {
        return List.copyOf(audiences);
    }
}
