package com.pablocoviza.assistant.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Cloud Run (infra/modulos/servicio) frente a application.yml y chat-web.yml, que importa: una
 * variable de entorno mal escrita no da error, la app usa el valor por defecto y en Cloud Run no
 * arranca o arranca como dev. Lo mismo con las rutas de los secretos: un fichero que no está donde lo busca la app se
 * ignora en silencio (optional:file).
 */
class CloudRunEnvTest {

    private static final Path SERVICIO = Path.of("infra/modulos/servicio/main.tf");
    private static final Path SERVICIO_VARIABLES = Path.of("infra/modulos/servicio/variables.tf");
    /** El rol de AWS del plan B de la IA (Claude en Bedrock): su confianza fija la audiencia y su permiso, el modelo. */
    private static final Path ROL_BEDROCK = Path.of("infra/aws/bedrock/variables.tf");
    private static final Path PRD = Path.of("infra/entornos/prd/main.tf");
    private static final Path APPLICATION = Path.of("src/main/resources/application.yml");
    /** Lo importa application.yml: sus variables también las lee la app. */
    private static final Path CHAT_WEB = Path.of("src/main/resources/chat-web.yml");
    private static final Pattern ENTORNO = Pattern.compile("entorno = \\{([^}]*)}");
    private static final Pattern VARIABLE = Pattern.compile("^\\s*([A-Z_]+)\\s*=", Pattern.MULTILINE);
    private static final Pattern SECRETO = Pattern.compile("carpeta = \"([^\"]+)\", fichero = \"([^\"]+)\"");

    /** Las de Spring Boot no van en application.yml: se enlazan solas a su propiedad. */
    private static final Map<String, String> DE_SPRING = Map.of(
            "SPRING_PROFILES_ACTIVE", "spring.profiles.active",
            "SPRING_LIFECYCLE_TIMEOUTPERSHUTDOWNPHASE", "spring.lifecycle.timeout-per-shutdown-phase");

    @Test
    void cadaVariableLaLeeLaApp() throws IOException {
        String servicio = Files.readString(SERVICIO);
        String application = Files.readString(APPLICATION) + Files.readString(CHAT_WEB);
        Matcher bloque = ENTORNO.matcher(servicio);
        assertThat(bloque.find()).as("bloque entorno en " + SERVICIO).isTrue();

        List<String> variables = new ArrayList<>();
        Matcher variable = VARIABLE.matcher(bloque.group(1));
        while (variable.find()) {
            variables.add(variable.group(1));
        }

        // Las del plan B de la IA, para que el patrón de arriba llegue hasta ellas: si una llave de más lo cortara, las
        // demás no se comprobarían y una errata pasaría en silencio.
        assertThat(variables).contains("GCP_PROJECT", "ASSISTANT_ENV", "WHATSAPP_API_BASE_URL", "SPRING_PROFILES_ACTIVE",
                "WEB_CHAT_ENABLED", "GEMINI_VERTEX_ENABLED", "CLAUDE_BEDROCK_ENABLED", "CLAUDE_BEDROCK_ROLE_ARN",
                "CLAUDE_BEDROCK_MODEL", "CLAUDE_BEDROCK_AUDIENCE", "PANEL_HOST");
        for (String nombre : variables) {
            if (!DE_SPRING.containsKey(nombre)) {
                assertThat(application).as(nombre + " en application.yml").contains("${" + nombre + ":");
            }
        }
    }

    /**
     * El token que la app pide a Google lleva la audiencia que le da Terraform al servicio, y el rol de AWS solo deja
     * asumirlo a esa audiencia: si no coinciden, AWS lo rechaza y el plan B no funciona el día que haga falta. Lo mismo
     * con el modelo: el rol solo deja llamar al que usa la app por defecto.
     */
    @Test
    void elServicioPideLaAudienciaYElModeloQueDejaElRolDeAws() throws IOException {
        String servicio = Files.readString(SERVICIO);
        String variablesServicio = Files.readString(SERVICIO_VARIABLES);
        String variablesRol = Files.readString(ROL_BEDROCK);

        String nombre = defecto(variablesServicio, "nombre");
        Matcher audienciaDelServicio = Pattern.compile("bedrock_audience\\s*=\\s*\"([^\"]+)\"").matcher(servicio);
        assertThat(audienciaDelServicio.find()).as("local bedrock_audience en " + SERVICIO).isTrue();
        assertThat(audienciaDelServicio.group(1).replace("${var.nombre}", nombre))
                .isEqualTo(defecto(variablesRol, "audience"));

        // El rol deja llamar al modelo regional (model_id) y a su perfil de inferencia de la UE (eu.<model_id>); el
        // servicio usa el perfil, porque el regional no admitía llamadas sueltas el 1/11/2026.
        String modelo = defecto(variablesServicio, "claude_bedrock_model");
        String modeloDelRol = defecto(variablesRol, "model_id");
        assertThat(modelo).isIn(modeloDelRol, "eu." + modeloDelRol);
        assertThat(Files.readString(APPLICATION)).contains("${CLAUDE_BEDROCK_MODEL:" + modelo + "}");
        // prd pasa siempre el suyo: el mismo que el módulo y application.yml, o el plan desplegaría otro modelo.
        assertThat(defecto(Files.readString(PRD), "claude_bedrock_model")).isEqualTo(modelo);
    }

    /** El valor por defecto (una cadena) de una variable de Terraform. */
    private static String defecto(String variables, String nombre) {
        Matcher bloque = Pattern.compile("variable \"" + nombre + "\" \\{[^}]*?default\\s*=\\s*\"([^\"]*)\"")
                .matcher(variables);
        assertThat(bloque.find()).as("variable " + nombre).isTrue();
        return bloque.group(1);
    }

    @Test
    void losSecretosSeMontanDondeLosBuscaLaApp() throws IOException {
        String servicio = Files.readString(SERVICIO);
        String application = Files.readString(APPLICATION);
        List<String> rutas = new ArrayList<>();
        Matcher secreto = SECRETO.matcher(servicio);
        while (secreto.find()) {
            rutas.add(secreto.group(1) + "/" + secreto.group(2));
        }

        assertThat(rutas).containsExactlyInAnyOrder("/secrets/assistant-secrets.yml", "/negocios/assistant-businesses.yml");
        for (String ruta : rutas) {
            assertThat(application).contains(":" + ruta + "}");
        }
    }
}
