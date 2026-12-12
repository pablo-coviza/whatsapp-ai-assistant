package com.pablocoviza.assistant.driven.gcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.IdToken;
import com.google.auth.oauth2.IdTokenProvider;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * El adaptador con la librería real de Google y unas credenciales que dan id tokens como las de Cloud Run (el servidor
 * de metadatos): se pide un token por audiencia, se guarda mientras vale y se renueva antes de que caduque.
 */
class AdcGoogleIdTokensTest {

    private final FakeCredentials credentials = new FakeCredentials();
    private final AtomicInteger loaded = new AtomicInteger();
    private final AdcGoogleIdTokens tokens = new AdcGoogleIdTokens(() -> {
        loaded.incrementAndGet();
        return credentials;
    });

    @Test
    void nuncaBuscaLasCredencialesAntesDelPrimerToken() {
        assertThat(loaded).hasValue(0);
    }

    @Test
    void pideUnTokenParaLaAudienciaYLoReutilizaMientrasVale() {
        credentials.lifetime = Duration.ofHours(1);

        String first = tokens.idToken("wa-entrada-bedrock");
        String second = tokens.idToken("wa-entrada-bedrock");

        assertThat(first).isEqualTo(second);
        assertThat(credentials.audiences).containsExactly("wa-entrada-bedrock");
        assertThat(loaded).hasValue(1);
    }

    @Test
    void cadaAudienciaTieneSuToken() {
        credentials.lifetime = Duration.ofHours(1);

        String bedrock = tokens.idToken("wa-entrada-bedrock");
        String otra = tokens.idToken("otro-destino");

        assertThat(bedrock).isNotEqualTo(otra);
        assertThat(credentials.audiences).containsExactly("wa-entrada-bedrock", "otro-destino");
        // Las credenciales se buscan una sola vez para todas las audiencias.
        assertThat(loaded).hasValue(1);
    }

    @Test
    void renuevaElTokenCuandoVaACaducar() {
        credentials.lifetime = Duration.ofSeconds(10);

        tokens.idToken("wa-entrada-bedrock");
        tokens.idToken("wa-entrada-bedrock");

        assertThat(credentials.audiences).containsExactly("wa-entrada-bedrock", "wa-entrada-bedrock");
    }

    @Test
    void siGoogleNoDaElTokenLaLlamadaFalla() {
        credentials.failing = true;

        assertThatThrownBy(() -> tokens.idToken("wa-entrada-bedrock"))
                .isInstanceOf(RuntimeException.class)
                .hasCauseInstanceOf(IOException.class);
    }

    @Test
    void unasCredencialesQueNoDanIdTokensSeRechazanConUnMensajeClaro() {
        AdcGoogleIdTokens sinIdTokens = new AdcGoogleIdTokens(() -> GoogleCredentials.create(new AccessToken("prueba", null)));

        assertThatThrownBy(() -> sinIdTokens.idToken("wa-entrada-bedrock"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("token de identidad");
    }

    @Test
    void sinAudienciaNoHayToken() {
        assertThatThrownBy(() -> tokens.idToken(" ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tokens.idToken(null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(loaded).hasValue(0);
    }

    /** Credenciales que firman un id token distinto en cada petición, con la vida que se les diga. */
    private static final class FakeCredentials extends GoogleCredentials implements IdTokenProvider {

        final List<String> audiences = new ArrayList<>();
        Duration lifetime = Duration.ofHours(1);
        boolean failing;

        @Override
        public IdToken idTokenWithAudience(String targetAudience, List<Option> options) throws IOException {
            if (failing) {
                throw new IOException("servidor de metadatos caído");
            }
            audiences.add(targetAudience);
            Instant now = Instant.now();
            return IdToken.create(jwt(targetAudience, now, now.plus(lifetime), audiences.size()));
        }

        /** Un JWT con su forma (cabecera.carga.firma) y la caducidad en exp; la firma no se comprueba aquí. */
        private static String jwt(String audience, Instant issuedAt, Instant expires, int serial) {
            Base64.Encoder base64 = Base64.getUrlEncoder().withoutPadding();
            String header = base64.encodeToString("{\"alg\":\"RS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
            String payload = base64.encodeToString(("{\"iss\":\"https://accounts.google.com\",\"aud\":\"" + audience
                    + "\",\"sub\":\"100000000000000000001\",\"jti\":\"" + serial + "\",\"iat\":" + issuedAt.getEpochSecond()
                    + ",\"exp\":" + expires.getEpochSecond() + "}").getBytes(StandardCharsets.UTF_8));
            return header + "." + payload + "." + base64.encodeToString("firma".getBytes(StandardCharsets.UTF_8));
        }
    }
}
