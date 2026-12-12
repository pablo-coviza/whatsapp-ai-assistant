package com.pablocoviza.assistant.driven.gcp;

import com.google.auth.oauth2.GoogleCredentials;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;

/**
 * Un token de acceso de Google para llamar a sus API por HTTP con la identidad de la aplicación (en Cloud Run, la
 * cuenta de servicio sa-wa-entrada, por el servidor de metadatos). Los tests lo cambian por un token fijo.
 */
public interface GoogleAccessTokens {

    String token();

    /** Las credenciales por defecto de la aplicación, con el ámbito de las API de Google Cloud. */
    static GoogleAccessTokens applicationDefault() {
        GoogleCredentials credentials;
        try {
            credentials = GoogleCredentials.getApplicationDefault()
                    .createScoped(List.of("https://www.googleapis.com/auth/cloud-platform"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return () -> {
            try {
                credentials.refreshIfExpired();
                return credentials.getAccessToken().getTokenValue();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }
}
