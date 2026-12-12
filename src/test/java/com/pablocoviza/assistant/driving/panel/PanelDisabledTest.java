package com.pablocoviza.assistant.driving.panel;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.support.FakeAiProvider;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.ActiveProfiles;

/** Apagado (lo normal, y sin clave ni correo), el panel del negocio no existe. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class PanelDisabledTest {

    @LocalServerPort
    private int port;

    @Test
    void apagadoLasRutasNoExisten() throws Exception {
        for (String path : List.of("/panel", "/panel/enlace", "/panel/sesion", "/panel/api/resumen")) {
            HttpResponse<String> response = HttpClient.newHttpClient().send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                            .header("Content-Type", "application/json")
                            .method(path.equals("/panel") || path.endsWith("resumen") ? "GET" : "POST",
                                    HttpRequest.BodyPublishers.ofString("{}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());

            assertThat(response.statusCode()).as(path).isEqualTo(404);
        }
    }

    @TestConfiguration
    static class TestBeans {

        @Bean
        List<AiProvider> aiProviders() {
            return List.of(new FakeAiProvider("claude-vertex"));
        }
    }
}
