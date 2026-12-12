package com.pablocoviza.assistant.driving.signup;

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

/** Apagada (lo normal, y sin configuración de Embedded Signup), la página de alta no existe. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class SignupDisabledTest {

    @LocalServerPort
    private int port;

    @Test
    void apagadaLasRutasNoExisten() throws Exception {
        for (String path : List.of("/alta", "/alta/comprobar", "/alta/canje", "/alta/aviso")) {
            HttpResponse<String> response = HttpClient.newHttpClient().send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                            .header("Content-Type", "application/json")
                            .method(path.equals("/alta") ? "GET" : "POST", HttpRequest.BodyPublishers.ofString("{}"))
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
