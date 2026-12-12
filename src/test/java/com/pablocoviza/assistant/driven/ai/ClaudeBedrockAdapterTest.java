package com.pablocoviza.assistant.driven.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.anthropic.bedrock.backends.BedrockMantleBackend;
import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.pablocoviza.assistant.application.port.out.AiProviderException;
import com.pablocoviza.assistant.application.port.out.GoogleIdTokens;
import com.pablocoviza.assistant.domain.model.AiRequest;
import com.pablocoviza.assistant.domain.model.AiResponse;
import com.pablocoviza.assistant.domain.model.AiStopReason;
import com.pablocoviza.assistant.domain.model.TokenUsage;
import com.pablocoviza.assistant.support.FakeGoogleIdTokens;
import com.pablocoviza.assistant.support.StubHttpServer;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.regions.Region;

/**
 * Claude en Bedrock con el SDK real y dos servidores locales: uno hace de AWS STS (cambia el token de Google por
 * credenciales de una hora, sin clave previa) y otro de Bedrock (endpoint bedrock-mantle). Se prueba el recorrido
 * entero: el token de Google va a STS con el rol, las credenciales firman la llamada a Bedrock con SigV4, y los
 * fallos de Bedrock se clasifican como los de Vertex. Los hechos del endpoint, de Anthropic, «Claude in Amazon
 * Bedrock» (29/10/2026): POST /anthropic/v1/messages, servicio de firma bedrock-mantle y modelo anthropic.claude-haiku-4-5.
 */
class ClaudeBedrockAdapterTest {

    private static final AiRequest REQUEST = new AiRequest("Eres el asistente de Estudio Nora.", "¿Precio del facial?", 400);
    private static final String ROLE_ARN = "arn:aws:iam::123456789012:role/wa-entrada-bedrock";
    private static final String AUDIENCE = "wa-entrada-bedrock";
    // El regional, como en producción (application.yml): en bedrock-mantle el nombre sin prefijo es «una sola región».
    private static final String MODEL = "anthropic.claude-haiku-4-5";
    private static final String ACCESS_KEY = "ASIAFAKEACCESSKEY0001";
    private static final String SESSION_TOKEN = "token-de-sesion-de-prueba";

    private final StubHttpServer sts = new StubHttpServer();
    private final StubHttpServer bedrock = new StubHttpServer();
    private final FakeGoogleIdTokens googleTokens = new FakeGoogleIdTokens();
    private final AnthropicClient client = client(googleTokens);
    // Sin effort: Haiku 4.5 no lo admite (Anthropic, «Effort», 1/11/2026), así que no se manda output_config.
    private final ClaudeAdapter adapter = new ClaudeAdapter("claude-bedrock", client, MODEL, null);

    private AnthropicClient client(GoogleIdTokens tokens) {
        return AnthropicOkHttpClient.builder()
                .backend(BedrockMantleBackend.builder()
                        .region(Region.EU_WEST_1)
                        .awsCredentialsProvider(StsWebIdentityCredentials.provider(
                                Region.EU_WEST_1, ROLE_ARN, AUDIENCE, tokens, URI.create(sts.baseUrl())))
                        // La base de verdad es https://bedrock-mantle.eu-west-1.api.aws/anthropic: aquí, la del servidor local.
                        .baseUrl(bedrock.baseUrl() + "/anthropic")
                        .build())
                .timeout(Duration.ofSeconds(5))
                .maxRetries(0)
                .build();
    }

    @AfterEach
    void tearDown() {
        sts.close();
        bedrock.close();
    }

    /**
     * Google colgado (el servidor de metadatos de Cloud Run no contesta): el fallo llega en el plazo del token (3 s), como
     * un fallo de la llamada, sin haber salido nada hacia STS ni hacia Bedrock. Antes se esperaba sin límite y la cadena
     * de IA no podía pasar al siguiente proveedor (revisión del 29/10/2026, resiliencia).
     */
    @Test
    void siGoogleNoDaElTokenATiempoElFalloLlegaEnSegundosSinLlamarANadie() {
        GoogleIdTokens hung = audience -> {
            try {
                Thread.sleep(Duration.ofMinutes(1));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrumpido");
            }
            return FakeGoogleIdTokens.TOKEN;
        };
        ClaudeAdapter conGoogleColgado = new ClaudeAdapter("claude-bedrock", client(hung), MODEL, null);
        long start = System.nanoTime();

        assertThatThrownBy(() -> conGoogleColgado.generate(REQUEST)).isInstanceOf(AiProviderException.class)
                .satisfies(e -> {
                    assertThat(((AiProviderException) e).kind()).isEqualTo(AiProviderException.Kind.ERROR);
                    assertThat(e.getMessage()).doesNotContain(FakeGoogleIdTokens.TOKEN);
                });

        assertThat(Duration.ofNanos(System.nanoTime() - start))
                .isGreaterThanOrEqualTo(StsWebIdentityCredentials.TOKEN_TIMEOUT.minusMillis(100))
                .isLessThan(Duration.ofSeconds(8));
        assertThat(sts.requests()).isZero();
        assertThat(bedrock.requests()).isZero();
    }

    /** El día que Bedrock pase a un modelo que admita effort (Haiku 5.5), output_config viaja firmado igual. */
    @Test
    void conEsfuerzoLoMandaEnOutputConfig() {
        sts.respond(200, stsResponse(Instant.now().plus(Duration.ofHours(1))), Map.of("Content-Type", "text/xml"));
        bedrock.respond(200, message("end_turn", "La limpieza facial son 45 €."));
        ClaudeAdapter conEsfuerzo = new ClaudeAdapter("claude-bedrock", client, MODEL, "low");

        conEsfuerzo.generate(REQUEST);

        assertThat(conEsfuerzo.effort()).isEqualTo("low");
        assertThat(bedrock.requestLog().get(0).body())
                .contains("\"output_config\":{\"effort\":\"low\"}")
                .contains("\"type\":\"disabled\"");
    }

    @Test
    void cambiaElTokenDeGooglePorCredencialesYFirmaLaLlamadaAClaude() {
        sts.respond(200, stsResponse(Instant.now().plus(Duration.ofHours(1))), Map.of("Content-Type", "text/xml"));
        bedrock.respond(200, message("end_turn", "La limpieza facial son 45 €."));

        AiResponse response = adapter.generate(REQUEST);

        assertThat(response).isEqualTo(new AiResponse("La limpieza facial son 45 €.", "claude-bedrock",
                new TokenUsage(1200, 3000, 500, 25, 0), MODEL, AiStopReason.END_TURN));
        assertThat(adapter.model()).isEqualTo(MODEL);
        assertThat(adapter.effort()).isNull();

        // STS: AssumeRoleWithWebIdentity con el rol, el token de Google pedido para la audiencia del rol y una hora.
        assertThat(sts.requests()).isEqualTo(1);
        StubHttpServer.Request stsRequest = sts.requestLog().get(0);
        assertThat(stsRequest.method()).isEqualTo("POST");
        assertThat(form(stsRequest.body()))
                .containsEntry("Action", "AssumeRoleWithWebIdentity")
                .containsEntry("RoleArn", ROLE_ARN)
                .containsEntry("RoleSessionName", "wa-entrada")
                .containsEntry("WebIdentityToken", FakeGoogleIdTokens.TOKEN)
                .containsEntry("DurationSeconds", "3600");
        assertThat(googleTokens.audiences()).containsExactly(AUDIENCE);
        // Sin ninguna clave de AWS antes: la llamada a STS va sin firmar.
        assertThat(stsRequest.header("Authorization")).isNull();
        assertThat(stsRequest.header("X-Amz-Security-Token")).isNull();

        // Bedrock: ruta del endpoint, firma SigV4 de la región y el servicio, y las credenciales que dio STS.
        assertThat(bedrock.requests()).isEqualTo(1);
        StubHttpServer.Request claude = bedrock.requestLog().get(0);
        assertThat(claude.method()).isEqualTo("POST");
        assertThat(claude.path()).isEqualTo("/anthropic/v1/messages");
        assertThat(claude.header("Authorization"))
                .startsWith("AWS4-HMAC-SHA256 Credential=" + ACCESS_KEY + "/")
                .contains("/eu-west-1/bedrock-mantle/aws4_request");
        assertThat(claude.header("X-Amz-Security-Token")).isEqualTo(SESSION_TOKEN);
        assertThat(claude.header("anthropic-version")).isEqualTo("2023-06-01");
        assertThat(claude.body())
                .contains("\"model\":\"" + MODEL + "\"")
                .contains("\"max_tokens\":400")
                .contains("\"type\":\"disabled\"")
                .doesNotContain("output_config")
                .doesNotContain("effort")
                .contains("Eres el asistente de Estudio Nora.");
    }

    @Test
    void lasCredencialesDeUnaHoraSeReutilizanEntreLlamadas() {
        sts.respond(200, stsResponse(Instant.now().plus(Duration.ofHours(1))), Map.of("Content-Type", "text/xml"));
        bedrock.respond(200, message("end_turn", "Son 45 €."));

        adapter.generate(REQUEST);
        adapter.generate(REQUEST);
        adapter.generate(REQUEST);

        assertThat(bedrock.requests()).isEqualTo(3);
        // Una sola ida a STS y un solo token de Google: no se renueva hasta que van a caducar.
        assertThat(sts.requests()).isEqualTo(1);
        assertThat(googleTokens.audiences()).hasSize(1);
    }

    @Test
    void conLasCredencialesPorCaducarPideOtroTokenDeGoogle() {
        // Caducan en 30 segundos: ya dentro del minuto en que el SDK las da por caducadas (staleTime), así que cada
        // llamada las renueva sin esperar. Con una caducidad entre 1 y 5 minutos el SDK renueva en un momento al azar de
        // esa ventana (prefetch con jitter) y el test sería inestable.
        sts.respond(200, stsResponse(Instant.now().plus(Duration.ofSeconds(30))), Map.of("Content-Type", "text/xml"));
        bedrock.respond(200, message("end_turn", "Son 45 €."));

        adapter.generate(REQUEST);
        adapter.generate(REQUEST);

        assertThat(sts.requests()).isEqualTo(2);
        // El token de Google se pide en cada renovación, no se guarda el primero.
        assertThat(googleTokens.audiences()).containsExactly(AUDIENCE, AUDIENCE);
    }

    @Test
    void unLimiteDeBedrockSeClasificaComoLimite() {
        sts.respond(200, stsResponse(Instant.now().plus(Duration.ofHours(1))), Map.of("Content-Type", "text/xml"));
        bedrock.respond(429, "{\"message\":\"Too many requests, please wait before trying again.\"}",
                Map.of("x-amzn-ErrorType", "ThrottlingException"));

        assertThatThrownBy(() -> adapter.generate(REQUEST)).isInstanceOf(AiProviderException.class)
                .extracting(e -> ((AiProviderException) e).kind()).isEqualTo(AiProviderException.Kind.LIMITE);
        // Sin reintentos del SDK: los decide la cadena.
        assertThat(bedrock.requests()).isEqualTo(1);
    }

    @Test
    void unErrorDeServidorDeBedrockSeClasificaComoErrorDeServidor() {
        sts.respond(200, stsResponse(Instant.now().plus(Duration.ofHours(1))), Map.of("Content-Type", "text/xml"));
        bedrock.respond(500, "{\"message\":\"Internal server error\"}", Map.of("x-amzn-ErrorType", "InternalServerException"));

        assertThatThrownBy(() -> adapter.generate(REQUEST)).isInstanceOf(AiProviderException.class)
                .extracting(e -> ((AiProviderException) e).kind()).isEqualTo(AiProviderException.Kind.ERROR_SERVIDOR);
        assertThat(bedrock.requests()).isEqualTo(1);
    }

    @Test
    void siAwsRechazaElTokenNoSeLlamaAClaudeYElFalloEsDeLaLlamada() {
        sts.respond(403, """
                <ErrorResponse xmlns="https://sts.amazonaws.com/doc/2011-06-15/">
                  <Error><Type>Sender</Type><Code>AccessDenied</Code><Message>Not authorized to perform sts:AssumeRoleWithWebIdentity</Message></Error>
                  <RequestId>0000-fake</RequestId>
                </ErrorResponse>
                """, Map.of("Content-Type", "text/xml"));
        bedrock.respond(200, message("end_turn", "No debería llegar."));

        assertThatThrownBy(() -> adapter.generate(REQUEST)).isInstanceOf(AiProviderException.class)
                .satisfies(e -> {
                    assertThat(((AiProviderException) e).kind()).isEqualTo(AiProviderException.Kind.ERROR);
                    // Ni el mensaje que verá la cadena lleva el token de Google.
                    assertThat(e.getMessage()).doesNotContain(FakeGoogleIdTokens.TOKEN);
                });
        // Sin credenciales no sale nada hacia Bedrock.
        assertThat(bedrock.requests()).isZero();
    }

    /** La respuesta de AssumeRoleWithWebIdentity (formato de la API Query de STS). */
    private static String stsResponse(Instant expiration) {
        return """
                <AssumeRoleWithWebIdentityResponse xmlns="https://sts.amazonaws.com/doc/2011-06-15/">
                  <AssumeRoleWithWebIdentityResult>
                    <SubjectFromWebIdentityToken>100000000000000000001</SubjectFromWebIdentityToken>
                    <Audience>wa-entrada-bedrock</Audience>
                    <AssumedRoleUser>
                      <AssumedRoleId>AROAFAKEROLEID0001:wa-entrada</AssumedRoleId>
                      <Arn>arn:aws:sts::123456789012:assumed-role/wa-entrada-bedrock/wa-entrada</Arn>
                    </AssumedRoleUser>
                    <Provider>accounts.google.com</Provider>
                    <Credentials>
                      <AccessKeyId>%s</AccessKeyId>
                      <SecretAccessKey>clave-secreta-de-prueba-0000000000000000000</SecretAccessKey>
                      <SessionToken>%s</SessionToken>
                      <Expiration>%s</Expiration>
                    </Credentials>
                  </AssumeRoleWithWebIdentityResult>
                  <ResponseMetadata><RequestId>0000-fake</RequestId></ResponseMetadata>
                </AssumeRoleWithWebIdentityResponse>
                """.formatted(ACCESS_KEY, SESSION_TOKEN, expiration);
    }

    private static String message(String stopReason, String text) {
        return """
                {"id":"msg_01","type":"message","role":"assistant","model":"%s",
                 "content":[{"type":"text","text":"%s"}],
                 "stop_reason":"%s","stop_sequence":null,
                 "usage":{"input_tokens":1200,"cache_read_input_tokens":3000,"cache_creation_input_tokens":500,"output_tokens":25}}
                """.formatted(MODEL, text, stopReason);
    }

    /** Un cuerpo application/x-www-form-urlencoded, como lo manda la API Query de STS. */
    private static Map<String, String> form(String body) {
        Map<String, String> fields = new LinkedHashMap<>();
        Arrays.stream(body.split("&")).forEach(pair -> {
            String[] keyValue = pair.split("=", 2);
            fields.put(URLDecoder.decode(keyValue[0], StandardCharsets.UTF_8),
                    URLDecoder.decode(keyValue.length > 1 ? keyValue[1] : "", StandardCharsets.UTF_8));
        });
        return fields;
    }
}
