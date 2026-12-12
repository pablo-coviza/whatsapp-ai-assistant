package com.pablocoviza.assistant.driving.web;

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

/**
 * Sin encender ninguno (lo normal), los chats de la web no existen: las rutas dan 404 y no hay CORS. Un chat apagado
 * puede estar a medias: no se valida ni impide arrancar.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "assistant.web-chats.peluqueria-lola.allowed-origins=https://peluquerialola.example",
        "assistant.web-chats.peluqueria-lola.name=Peluquería Lola"})
@ActiveProfiles("test")
class WebChatDisabledTest {

    @LocalServerPort
    private int port;

    @Test
    void apagadosLasRutasNoExisten() throws Exception {
        for (String[] chat : new String[][] {
                {"/web/chat", WebChatScenarios.WEB},
                {"/web/chat/pablo-coviza", WebChatScenarios.WEB},
                {"/web/chat/peluqueria-lola", "https://peluquerialola.example"}}) {
            HttpResponse<String> response = HttpClient.newHttpClient().send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + port + chat[0]))
                            .header("Content-Type", "application/json")
                            .header("Origin", chat[1])
                            .POST(HttpRequest.BodyPublishers.ofString(
                                    "{\"conversacion\":\"0b5b8a1e-3c1f-4c55-9d7c-5a0f0e6f2a11\",\"mensaje\":\"hola\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());

            assertThat(response.statusCode()).as(chat[0]).isEqualTo(404);
            assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).as(chat[0]).isEmpty();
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
