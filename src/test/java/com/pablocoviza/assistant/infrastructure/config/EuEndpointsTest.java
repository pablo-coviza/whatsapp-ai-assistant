package com.pablocoviza.assistant.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.anthropic.bedrock.backends.BedrockMantleBackend;
import com.anthropic.vertex.backends.VertexBackend;
import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.genai.ApiClient;
import com.google.genai.Client;
import java.io.IOException;
import java.lang.reflect.Field;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import software.amazon.awssdk.regions.Region;

/**
 * Con los valores por defecto de application.yml, cada SDK llama a un endpoint que
 * procesa dentro de la UE: Claude, a europe-west1 (Bélgica; Google confirmó el
 * 6/11/2026 que Claude no tiene endpoint multirregión eu), y Gemini, a la multirregión
 * eu (aiplatform.eu.rep.googleapis.com; en europe-west1 no hay ningún Gemini vigente).
 * Nunca el global, que puede servir desde cualquier región. Si cambia la configuración
 * o un SDK deja de traducir la región así, este test falla. Lo mismo con el plan B,
 * Claude en Bedrock: Irlanda (eu-west-1).
 */
class EuEndpointsTest {

    private static final String EU_HOST = "https://aiplatform.eu.rep.googleapis.com";
    private static final String CLAUDE_HOST = "https://europe-west1-aiplatform.googleapis.com";
    private static final GoogleCredentials CREDENTIALS = GoogleCredentials.create(new AccessToken("prueba", null));

    /**
     * Claude va a europe-west1 (Bélgica): Google confirmó el 6/11/2026, al dar la cuota, que Claude no tiene endpoint
     * multirregión eu y que en Europa se despliega ahí. Sigue siendo la UE.
     */
    @Test
    void claudeVaAlEndpointDeBelgica() throws IOException {
        StandardEnvironment env = defaults();

        VertexBackend backend = VertexBackend.builder()
                .project("acme-wa-stg")
                .region(env.getProperty("assistant.ai.claude-vertex.region"))
                .googleCredentials(CREDENTIALS)
                .build();

        assertThat(env.getProperty("assistant.ai.claude-vertex.region")).isEqualTo("europe-west1");
        assertThat(backend.baseUrl()).isEqualTo(CLAUDE_HOST);
        assertThat(env.getProperty("assistant.ai.claude-vertex.model")).isEqualTo("claude-haiku-5-5");
    }

    @Test
    void geminiVaAlEndpointDeLaUe() throws Exception {
        StandardEnvironment env = defaults();

        Client client = Client.builder()
                .vertexAI(true)
                .project("acme-wa-stg")
                .location(env.getProperty("assistant.ai.gemini-vertex.location"))
                .credentials(CREDENTIALS)
                .build();

        // El SDK no expone su cliente HTTP: se lee por reflexión para fijar a qué host llama.
        Field field = Client.class.getDeclaredField("apiClient");
        field.setAccessible(true);
        ApiClient apiClient = (ApiClient) field.get(client);
        assertThat(apiClient.httpOptions().baseUrl()).hasValueSatisfying(url -> assertThat(url).startsWith(EU_HOST));
        assertThat(env.getProperty("assistant.ai.gemini-vertex.model")).isEqualTo("gemini-3.1-flash-lite");
    }

    /**
     * Claude en Bedrock, apagado y con sus valores por defecto: la región de la UE (Irlanda), que el SDK traduce al
     * endpoint de bedrock-mantle de esa región, y el modelo regional (Anthropic, «Claude in Amazon Bedrock»,
     * 29/10/2026). El rol y la audiencia no tienen valor por defecto: los pone Terraform.
     */
    @Test
    void bedrockVaALaIrlandaYEstaApagadoPorDefecto() throws IOException {
        StandardEnvironment env = defaults();

        BedrockMantleBackend backend = BedrockMantleBackend.builder()
                .region(Region.of(env.getProperty("assistant.ai.claude-bedrock.region")))
                .apiKey("prueba")
                .build();

        assertThat(backend.baseUrl()).isEqualTo("https://bedrock-mantle.eu-west-1.api.aws/anthropic");
        assertThat(env.getProperty("assistant.ai.claude-bedrock.enabled")).isEqualTo("false");
        assertThat(env.getProperty("assistant.ai.claude-bedrock.model")).isEqualTo("anthropic.claude-haiku-4-5");
        assertThat(env.getProperty("assistant.ai.claude-bedrock.effort")).isEmpty();
        assertThat(env.getProperty("assistant.ai.claude-vertex.effort")).isEqualTo("low");
        assertThat(env.getProperty("assistant.ai.claude-bedrock.role-arn")).isEmpty();
        assertThat(env.getProperty("assistant.ai.claude-bedrock.audience")).isEmpty();
        // Solo los tests los rellenan; si una variable de entorno los rellenara, AiProvidersConfiguration solo los admite en la UE.
        assertThat(env.getProperty("assistant.ai.claude-bedrock.sts-endpoint")).isEmpty();
        assertThat(env.getProperty("assistant.ai.claude-bedrock.base-url")).isEmpty();
    }

    /**
     * La tarifa de Haiku 4.5 regional en Bedrock: la de Anthropic (1 / 1,25 / 0,10 / 5, página de precios leída el 1/11/2026)
     * más un 10 % por ser regional. Desde el 1/11/2026: Haiku 5.5 no está en bedrock-mantle (docs/pendientes.md).
     */
    @Test
    void bedrockTienePrecioConLaTarifaRegional() throws IOException {
        StandardEnvironment env = defaults();
        String price = "assistant.pricing.models.claude-bedrock.";

        assertThat(env.getProperty(price + "input-usd-per-million")).isEqualTo("1.1");
        assertThat(env.getProperty(price + "cache-write-usd-per-million")).isEqualTo("1.375");
        assertThat(env.getProperty(price + "cache-read-usd-per-million")).isEqualTo("0.11");
        assertThat(env.getProperty(price + "output-usd-per-million")).isEqualTo("5.5");
    }

    /** application.yml con sus valores por defecto, sin las variables de entorno de quien ejecute el test. */
    static StandardEnvironment defaults() throws IOException {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        env.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"))
                .forEach(env.getPropertySources()::addLast);
        return env;
    }
}
