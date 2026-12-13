package com.pablocoviza.assistant.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.driving.panel.PanelController;
import com.pablocoviza.assistant.driving.signup.SignupController;
import com.pablocoviza.assistant.driving.web.WebChatAudioController;
import com.pablocoviza.assistant.driving.web.WebChatController;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Cloud Run guarda la IP de quien llama en su registro de peticiones, y la exclusión «peticiones-navegador» del sink
 * _Default (infra/modulos/observabilidad/main.tf) deja fuera del bucket las de los chats de la web, las de la página
 * de alta y las del panel del negocio. Cada ruta de esos controladores, también /web/chat/{id} de los clientes, tiene que quedar cubierta: si
 * mañana sale otra, esta prueba falla. El operador «:» de Cloud Logging es «contiene» (subcadena, sin distinguir
 * mayúsculas; documentación del lenguaje de consultas, comprobada el 26/10/2026): «requestUrl:"/web/chat"» cubre
 * «/web/chat/peluqueria-lola».
 */
class BrowserRequestsExclusionTest {

    private static final Path OBSERVABILIDAD = Path.of("infra/modulos/observabilidad/main.tf");
    private static final Pattern FILTRO = Pattern.compile("filtro_peticiones_navegador = join\\(\" AND \", \\[(.*?)]\\)",
            Pattern.DOTALL);
    /** En HCL las comillas del filtro van escapadas: httpRequest.requestUrl:\"/web/chat\". */
    private static final Pattern CONTIENE = Pattern.compile("httpRequest\\.requestUrl:\\\\\"([^\\\\]+)\\\\\"");

    @Test
    void cadaRutaDeLosChatsQuedaFueraDelBucket() throws IOException {
        List<String> patterns = patterns();

        assertThat(patterns).isNotEmpty();
        List<String> routes = new ArrayList<>(routes());
        routes.addAll(routes(WebChatAudioController.class));
        routes.addAll(routes(SignupController.class));
        routes.addAll(routes(PanelController.class));
        routes.add("/actuator/health/readiness");
        assertThat(routes).contains("/web/chat", "/web/chat/peluqueria-lola", "/web/chat-audio",
                "/web/chat-audio/peluqueria-lola", "/alta", "/alta/comprobar", "/alta/canje",
                "/panel", "/panel/enlace", "/panel/sesion", "/panel/api/citas", "/panel/api/bloqueos/{id}");
        for (String route : routes) {
            assertThat(patterns).as(route + " debe contener alguno de los textos del filtro")
                    .anyMatch(pattern -> route.toLowerCase().contains(pattern.toLowerCase()));
        }
    }

    @Test
    void elFiltroComparaPorSubcadenaNoPorIgualdad() throws IOException {
        Matcher block = FILTRO.matcher(Files.readString(OBSERVABILIDAD));
        assertThat(block.find()).isTrue();

        assertThat(block.group(1)).contains("LOG_ID(\\\"run.googleapis.com/requests\\\")")
                .doesNotContain("requestUrl=").doesNotContain("requestUrl =~");
    }

    /** Las rutas POST del controlador de los chats, con un id de ejemplo en lugar de {chat}. */
    private static List<String> routes() {
        return routes(WebChatController.class);
    }

    /** Las rutas GET, POST y DELETE de un controlador, con un id de ejemplo en lugar de {chat}. */
    private static List<String> routes(Class<?> controller) {
        String base = controller.getAnnotation(RequestMapping.class).value()[0];
        List<String> routes = new ArrayList<>();
        for (Method method : controller.getDeclaredMethods()) {
            PostMapping post = method.getAnnotation(PostMapping.class);
            if (post != null) {
                for (String path : post.path()) {
                    routes.add((base + path).replace("{chat}", "peluqueria-lola"));
                }
            }
            DeleteMapping delete = method.getAnnotation(DeleteMapping.class);
            if (delete != null) {
                for (String path : delete.path()) {
                    routes.add(base + path);
                }
            }
            GetMapping get = method.getAnnotation(GetMapping.class);
            if (get != null) {
                routes.add(base + (get.path().length == 0 ? "" : get.path()[0]));
            }
        }
        return routes;
    }

    private static List<String> patterns() throws IOException {
        Matcher block = FILTRO.matcher(Files.readString(OBSERVABILIDAD));
        assertThat(block.find()).as("filtro_peticiones_navegador en " + OBSERVABILIDAD).isTrue();
        List<String> patterns = new ArrayList<>();
        Matcher contains = CONTIENE.matcher(block.group(1));
        while (contains.find()) {
            patterns.add(contains.group(1));
        }
        return patterns;
    }
}
