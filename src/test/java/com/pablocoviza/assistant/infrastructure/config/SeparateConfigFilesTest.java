package com.pablocoviza.assistant.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.support.FakeAiProvider;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Arranca con las dos plantillas de config/ montadas por separado, como en
 * Cloud Run: las credenciales salen de un fichero y los negocios del otro.
 * Sin el perfil de test, que lo trae todo en un solo fichero.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "ASSISTANT_SECRETS_FILE=config/assistant-secrets.example.yml",
        "ASSISTANT_BUSINESSES_FILE=target/assistant-businesses-separados.yml",
        "assistant.storage.type=memory",
        "assistant.ai.claude-vertex.enabled=false",
        "assistant.ai.gemini-vertex.enabled=false",
        "assistant.whatsapp.api-base-url=http://localhost:1",
        // Las plantillas traen marcadores en lugar de claves: aquí van claves de prueba.
        "assistant.privacy.lookup-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAE=",
        "assistant.privacy.message-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAI=",
        "assistant.privacy.business-keys.estudio-nora=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAM=",
        "spring.main.allow-bean-definition-overriding=true"})
class SeparateConfigFilesTest {

    /**
     * La plantilla de negocios con el marcador <waba-id> sustituido, como la deja el script de alta al cerrar el alta:
     * la app no arranca con el marcador. Se escribe antes de que arranque el contexto.
     */
    static {
        try {
            Files.createDirectories(Path.of("target"));
            Files.writeString(Path.of("target/assistant-businesses-separados.yml"),
                    Files.readString(Path.of("config/assistant-businesses.example.yml")).replace("<waba-id>", "100000000000999"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Autowired
    private AssistantProperties properties;

    @Test
    void lasCredencialesYLosNegociosLleganDeSusFicheros() {
        assertThat(properties.whatsapp().appSecret()).isEqualTo("<App Secret de la app de Meta>");
        // Spring normaliza la clave de la plantilla; con ids numéricos reales queda igual.
        assertThat(properties.whatsapp().accessTokens()).containsValue("<token de acceso de sistema>");
        assertThat(properties.businesses()).extracting(AssistantProperties.BusinessConfig::id)
                .containsExactly("estudio-nora");
        // El correo: lo que no es secreto, del application.yml (apagado por defecto); el resto, de las credenciales.
        assertThat(properties.email().enabled()).isFalse();
        assertThat(properties.email().fromAddress()).isEqualTo("avisos@avisos.pablocoviza.com");
        assertThat(properties.email().secretKey()).isEqualTo("<Secret Key de Scaleway>");
        assertThat(properties.businesses()).extracting(AssistantProperties.BusinessConfig::ownerEmail)
                .containsExactly("negocio@negocio.example");
        assertThat(properties.businesses()).extracting(AssistantProperties.BusinessConfig::wabaId)
                .containsExactly("100000000000999");
    }

    @TestConfiguration
    static class TestBeans {

        @Bean
        List<AiProvider> aiProviders() {
            return List.of(new FakeAiProvider("claude-vertex"));
        }
    }
}
