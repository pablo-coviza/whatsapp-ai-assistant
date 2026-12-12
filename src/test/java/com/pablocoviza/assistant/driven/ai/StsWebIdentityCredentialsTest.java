package com.pablocoviza.assistant.driven.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.application.port.out.GoogleIdTokens;
import com.pablocoviza.assistant.support.FakeGoogleIdTokens;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/**
 * El plazo al pedir el token de identidad a Google (revisión del 29/10/2026, resiliencia): el servidor de metadatos de
 * Cloud Run colgado no puede dejar la llamada a Bedrock esperando más que el timeout del proveedor.
 */
class StsWebIdentityCredentialsTest {

    @Test
    void devuelveElTokenSiLlegaATiempo() {
        FakeGoogleIdTokens tokens = new FakeGoogleIdTokens();

        String token = StsWebIdentityCredentials.idTokenWithin(tokens, "wa-entrada-bedrock", Duration.ofSeconds(1));

        assertThat(token).isEqualTo(FakeGoogleIdTokens.TOKEN);
        assertThat(tokens.audiences()).containsExactly("wa-entrada-bedrock");
    }

    @Test
    void siGoogleNoContestaEnElPlazoFallaYDejaDeEsperar() {
        AtomicBoolean interrupted = new AtomicBoolean();
        CountDownLatch released = new CountDownLatch(1);
        GoogleIdTokens hung = audience -> {
            try {
                Thread.sleep(Duration.ofMinutes(1));
            } catch (InterruptedException e) {
                interrupted.set(true);
                released.countDown();
                throw new IllegalStateException("interrumpido");
            }
            return FakeGoogleIdTokens.TOKEN;
        };
        long start = System.nanoTime();

        assertThatThrownBy(() -> StsWebIdentityCredentials.idTokenWithin(hung, "wa-entrada-bedrock", Duration.ofSeconds(1)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Google no ha dado el token de identidad en 1 s");

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
        // El hilo que esperaba a Google se interrumpe: no queda nadie colgado detrás.
        assertThat(await(released)).isTrue();
        assertThat(interrupted).isTrue();
    }

    @Test
    void unFalloDeGoogleLlegaTalCualSinEnvolver() {
        IllegalStateException failure = new IllegalStateException("No se pudo pedir el token de Google");
        GoogleIdTokens failing = audience -> {
            throw failure;
        };

        assertThatThrownBy(() -> StsWebIdentityCredentials.idTokenWithin(failing, "wa-entrada-bedrock", Duration.ofSeconds(1)))
                .isSameAs(failure);
    }

    private static boolean await(CountDownLatch latch) {
        try {
            return latch.await(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
