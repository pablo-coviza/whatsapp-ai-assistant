package com.pablocoviza.assistant.driving.signup;

import com.pablocoviza.assistant.application.port.in.SignupUseCase;
import com.pablocoviza.assistant.application.port.in.SignupUseCase.Outcome;
import com.pablocoviza.assistant.application.settings.SignupSettings;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * La página de alta con Embedded Signup v4 (docs/arquitectura.md, 3.4), servida por el propio asistente en
 * GET /alta, pensada para el host «alta.&lt;dominio&gt;» (si assistant.signup.host está puesto, solo contesta a
 * ese host). Sin cookies, sin terceros salvo el SDK de Facebook que exige Embedded Signup, con una CSP que no
 * deja cargar nada más, y sin nada en los logs: la invitación va en el fragmento de la URL (#...), que el
 * navegador no manda al servidor, y las rutas POST solo llevan la invitación y lo que devuelve el SDK.
 *
 * <p>POST /alta/comprobar dice si la invitación vale; POST /alta/canje hace el alta con el code del SDK; POST
 * /alta/aviso deja rastro de que la ventana de Meta se cerró sin code (con el paso y el código de error que dio
 * Meta, nunca su texto). Todos contestan JSON con un «estado» de lista cerrada que la página traduce al negocio.
 */
@RestController
@RequestMapping("/alta")
@Conditional(SignupEnabled.class)
public class SignupController {

    static final int MAX_BODY_BYTES = 8 * 1024;
    /** El code de Embedded Signup y los ids de Meta, con la forma que tienen; lo demás, 400 sin mirar más. */
    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9_#-]{1,1024}");
    private static final Pattern META_ID = Pattern.compile("[0-9]{6,20}");
    private static final Pattern INVITATION = Pattern.compile("[A-Za-z0-9._-]{20,300}");
    /** El current_step del SDK de Meta (PHONE_NUMBER_SETUP...) y el rango del código de error que acepta el evento alta. */
    private static final Pattern STEP = Pattern.compile("[A-Z_]{1,64}");
    private static final int MAX_META_ERROR = 99_999_999;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SignupUseCase signup;
    private final SignupSettings settings;
    private final String template;
    private final JsonMapper jsonMapper = JsonMapper.builder(JsonFactory.builder()
                    .streamReadConstraints(StreamReadConstraints.builder()
                            .maxNestingDepth(4)
                            .maxStringLength(MAX_BODY_BYTES)
                            .build())
                    .build())
            .build();

    public SignupController(SignupUseCase signup, SignupSettings settings) {
        this.signup = signup;
        this.settings = settings;
        this.template = loadTemplate();
    }

    @GetMapping(produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> page(HttpServletRequest request) {
        if (!rightHost(request)) {
            return ResponseEntity.notFound().build();
        }
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        String nonce = Base64.getEncoder().encodeToString(bytes);
        String html = template
                .replace("{{appId}}", settings.appId())
                .replace("{{configId}}", settings.configId())
                .replace("{{version}}", settings.graphVersion())
                .replace("{{nonce}}", nonce);
        return ResponseEntity.ok()
                .contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8))
                .cacheControl(CacheControl.noStore())
                .header("Content-Security-Policy", csp(nonce))
                .header("X-Content-Type-Options", "nosniff")
                .header("Referrer-Policy", "no-referrer")
                .header("X-Frame-Options", "DENY")
                .header("Permissions-Policy", "camera=(), microphone=(), geolocation=()")
                .body(html);
    }

    @PostMapping(path = "/comprobar", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> check(HttpServletRequest request) throws IOException {
        if (!rightHost(request)) {
            return ResponseEntity.notFound().build();
        }
        SignupBody body = read(request);
        if (body == null || !valid(INVITATION, body.invitacion())) {
            return ResponseEntity.badRequest().build();
        }
        SignupUseCase.Check check = signup.check(body.invitacion());
        if (check.ok()) {
            return json(HttpStatus.OK, Map.of("estado", "ok", "negocio", check.business().value()));
        }
        return json(HttpStatus.UNPROCESSABLE_CONTENT, Map.of("estado", check.problem().name().toLowerCase(Locale.ROOT)));
    }

    @PostMapping(path = "/canje", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> complete(HttpServletRequest request) throws IOException {
        if (!rightHost(request)) {
            return ResponseEntity.notFound().build();
        }
        SignupBody body = read(request);
        if (body == null || !valid(INVITATION, body.invitacion()) || !valid(CODE, body.code())
                || (body.waba() != null && !valid(META_ID, body.waba()))
                || (body.numero() != null && !valid(META_ID, body.numero()))) {
            return ResponseEntity.badRequest().build();
        }
        Outcome outcome;
        try {
            outcome = signup.complete(body.invitacion(), body.code(), body.waba(), body.numero());
        } catch (RuntimeException e) {
            // Ya registrado por el servicio, sin el code ni el token.
            return json(HttpStatus.SERVICE_UNAVAILABLE, Map.of("estado", "error"));
        }
        return switch (outcome) {
            case Outcome.Done done -> json(HttpStatus.OK, Map.of(
                    "estado", "ok", "negocio", done.business().value(), "registrado", done.registered()));
            case Outcome.Rejected rejected -> json(HttpStatus.UNPROCESSABLE_CONTENT,
                    Map.of("estado", rejected.problem().name().toLowerCase(Locale.ROOT)));
        };
    }

    @PostMapping(path = "/aviso", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> windowClosed(HttpServletRequest request) throws IOException {
        if (!rightHost(request)) {
            return ResponseEntity.notFound().build();
        }
        SignupBody body = read(request);
        if (body == null || !valid(INVITATION, body.invitacion())
                || (body.paso() != null && !valid(STEP, body.paso()))
                || (body.error() != null && (body.error() < 0 || body.error() > MAX_META_ERROR))) {
            return ResponseEntity.badRequest().build();
        }
        SignupUseCase.Check check = signup.windowClosed(body.invitacion(), body.paso(), body.error());
        if (check.ok()) {
            return json(HttpStatus.OK, Map.of("estado", "ok"));
        }
        return json(HttpStatus.UNPROCESSABLE_CONTENT, Map.of("estado", check.problem().name().toLowerCase(Locale.ROOT)));
    }

    /** La CSP de la página: solo lo suyo (con nonce) y lo de Facebook que exige Embedded Signup. */
    static String csp(String nonce) {
        return "default-src 'none'; "
                + "script-src 'nonce-" + nonce + "' https://connect.facebook.net; "
                + "style-src 'nonce-" + nonce + "'; "
                + "connect-src 'self' https://www.facebook.com https://web.facebook.com https://graph.facebook.com; "
                + "frame-src https://www.facebook.com https://web.facebook.com https://staticxx.facebook.com; "
                + "img-src 'self' data: https://www.facebook.com https://web.facebook.com; "
                + "base-uri 'none'; form-action 'none'; frame-ancestors 'none'";
    }

    private boolean rightHost(HttpServletRequest request) {
        if (settings.host() == null) {
            return true;
        }
        String host = request.getHeader("Host");
        if (host == null) {
            return false;
        }
        int port = host.lastIndexOf(':');
        String name = (port > 0 ? host.substring(0, port) : host).toLowerCase(Locale.ROOT);
        return name.equals(settings.host());
    }

    /** El cuerpo, acotado y como JSON; null si no vale (400). */
    private SignupBody read(HttpServletRequest request) throws IOException {
        if (request.getContentLengthLong() > MAX_BODY_BYTES) {
            return null;
        }
        byte[] body;
        try (InputStream in = request.getInputStream()) {
            body = in.readNBytes(MAX_BODY_BYTES + 1);
        }
        if (body.length > MAX_BODY_BYTES) {
            return null;
        }
        try {
            return jsonMapper.readValue(body, SignupBody.class);
        } catch (JacksonException e) {
            return null;
        }
    }

    private static boolean valid(Pattern pattern, String value) {
        return value != null && pattern.matcher(value).matches();
    }

    /** Las respuestas JSON de la página, sin caché. */
    private static ResponseEntity<Map<String, Object>> json(HttpStatus status, Map<String, Object> body) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
    }

    private static String loadTemplate() {
        try (InputStream in = SignupController.class.getResourceAsStream("/alta/alta.html")) {
            if (in == null) {
                throw new IllegalStateException("Falta la página de alta (alta/alta.html)");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("No se ha podido leer la página de alta", e);
        }
    }
}
