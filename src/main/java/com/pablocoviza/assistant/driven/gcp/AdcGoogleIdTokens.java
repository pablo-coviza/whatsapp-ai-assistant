package com.pablocoviza.assistant.driven.gcp;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.IdTokenCredentials;
import com.google.auth.oauth2.IdTokenProvider;
import com.pablocoviza.assistant.application.port.out.GoogleIdTokens;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Los id tokens de Google de las credenciales por defecto de la aplicación: en Cloud Run, de la cuenta de servicio
 * sa-wa-entrada, por el servidor de metadatos (no hace falta ningún permiso ni ninguna clave). Las credenciales se
 * buscan al pedir el primer token y no al arrancar: con el plan B apagado esta clase no hace nada. Por cada audiencia
 * guarda su token y lo renueva cuando le quedan menos de unos minutos (IdTokenCredentials).
 */
public final class AdcGoogleIdTokens implements GoogleIdTokens {

    private final Supplier<GoogleCredentials> credentials;
    private final Map<String, IdTokenCredentials> byAudience = new ConcurrentHashMap<>();
    private volatile IdTokenProvider provider;

    /** credentials: las credenciales por defecto; los tests ponen unas suyas. Se piden al necesitar el primer token. */
    public AdcGoogleIdTokens(Supplier<GoogleCredentials> credentials) {
        this.credentials = Objects.requireNonNull(credentials, "credentials");
    }

    /** Las credenciales por defecto de la aplicación (GoogleCredentials.getApplicationDefault). */
    public static AdcGoogleIdTokens applicationDefault() {
        return new AdcGoogleIdTokens(() -> {
            try {
                return GoogleCredentials.getApplicationDefault();
            } catch (IOException e) {
                throw new UncheckedIOException("No hay credenciales de Google por defecto", e);
            }
        });
    }

    @Override
    public String idToken(String audience) {
        if (audience == null || audience.isBlank()) {
            throw new IllegalArgumentException("El token de identidad necesita una audiencia");
        }
        IdTokenCredentials token = byAudience.computeIfAbsent(audience, a -> IdTokenCredentials.newBuilder()
                .setIdTokenProvider(idTokenProvider())
                .setTargetAudience(a)
                .build());
        try {
            token.refreshIfExpired();
        } catch (IOException e) {
            throw new UncheckedIOException("Google no ha dado el token de identidad", e);
        }
        return token.getIdToken().getTokenValue();
    }

    private IdTokenProvider idTokenProvider() {
        IdTokenProvider found = provider;
        if (found == null) {
            GoogleCredentials loaded = credentials.get();
            if (!(loaded instanceof IdTokenProvider idTokenProvider)) {
                throw new IllegalStateException(
                        "Las credenciales de Google por defecto no saben dar un token de identidad ("
                                + loaded.getClass().getSimpleName() + ")");
            }
            provider = found = idTokenProvider;
        }
        return found;
    }
}
