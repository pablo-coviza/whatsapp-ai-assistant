package com.pablocoviza.assistant.driven.firestore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreOptions;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Un Firestore que acepta la conexión y nunca contesta (un servidor local que solo acepta): con los plazos de
 * FirestoreTimeouts, la llamada falla en segundos y no se queda colgada. Sin emulador: no hace falta.
 */
class FirestoreTimeoutsTest {

    private ServerSocket stuck;
    private final List<Socket> accepted = new ArrayList<>();
    private Thread acceptor;

    @BeforeEach
    void startStuckServer() throws IOException {
        stuck = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        acceptor = Thread.ofVirtual().start(() -> {
            try {
                while (!stuck.isClosed()) {
                    accepted.add(stuck.accept()); // y no se contesta nunca
                }
            } catch (IOException e) {
                // cerrado
            }
        });
    }

    @AfterEach
    void stop() throws IOException {
        stuck.close();
        for (Socket socket : accepted) {
            socket.close();
        }
    }

    @Test
    void unFirestoreQueNoContestaFallaEnSegundosYNoSeQuedaColgado() throws Exception {
        FirestoreOptions options = FirestoreTimeouts.apply(FirestoreOptions.newBuilder()
                .setProjectId("asistente-test")
                .setEmulatorHost("127.0.0.1:" + stuck.getLocalPort()))
                .build();
        try (Firestore firestore = options.getService()) {
            FirestoreUsageRepository usage = new FirestoreUsageRepository(firestore, Clock.systemUTC());
            Instant start = Instant.now();

            assertThatThrownBy(() -> usage.isMarked("colgado")).isInstanceOf(FirestoreAccessException.class);

            Duration elapsed = Duration.between(start, Instant.now());
            assertThat(elapsed).as("falla por el plazo, no por la red").isGreaterThan(Duration.ofSeconds(2))
                    .isLessThan(Duration.ofSeconds(20));
        }
    }
}
