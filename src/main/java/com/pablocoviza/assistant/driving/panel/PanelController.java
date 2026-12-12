package com.pablocoviza.assistant.driving.panel;

import com.pablocoviza.assistant.application.service.SafeErrors;
import com.pablocoviza.assistant.application.service.panel.PanelService;
import com.pablocoviza.assistant.driving.ClientIp;
import com.pablocoviza.assistant.application.service.panel.PanelService.PanelException;
import com.pablocoviza.assistant.application.service.panel.PanelService.PanelSession;
import com.pablocoviza.assistant.application.settings.PanelSettings;
import com.pablocoviza.assistant.domain.agenda.AgendaBlock;
import com.pablocoviza.assistant.domain.agenda.AgendaSettings;
import com.pablocoviza.assistant.domain.agenda.BookableService;
import com.pablocoviza.assistant.domain.agenda.ListedAppointment;
import com.pablocoviza.assistant.domain.agenda.Professional;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.ExcludedContact;
import com.pablocoviza.assistant.domain.model.LearnedAnswer;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * El panel del negocio (docs/panel-negocio.md), servido por el propio asistente en GET /panel. Sin cookies ni
 * terceros: el enlace del correo va en el fragmento de la URL (que el navegador no manda al servidor), la página lo
 * canjea en POST /panel/sesion por una sesión que guarda en la pestaña y manda en Authorization: Bearer en cada
 * llamada a /panel/api/…; sin ella o caducada, 401. Lo que no cuadra, 400 con un «motivo» de lista cerrada; lo que
 * falla por debajo, 503. Con assistant.panel.host puesto, solo contesta a ese host, como la página de alta.
 */
@RestController
@RequestMapping("/panel")
@Conditional(PanelEnabled.class)
public class PanelController {

    static final int MAX_BODY_BYTES = 8 * 1024;
    private static final Logger log = LoggerFactory.getLogger(PanelController.class);
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9._-]{40,300}");
    private static final Pattern EMAIL = Pattern.compile("[^\\s@]{1,64}@[^\\s@]{1,190}");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final PanelService panel;
    private final PanelSettings settings;
    private final String template;
    private final JsonMapper jsonMapper = JsonMapper.builder(JsonFactory.builder()
                    .streamReadConstraints(StreamReadConstraints.builder()
                            .maxNestingDepth(4)
                            .maxStringLength(MAX_BODY_BYTES)
                            .build())
                    .build())
            .build();

    public PanelController(PanelService panel, PanelSettings settings) {
        this.panel = panel;
        this.settings = settings;
        this.template = loadTemplate();
    }

    // ------------------------------------------------------------------------------------------ la página y el acceso

    @GetMapping(produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> page(HttpServletRequest request) {
        if (!rightHost(request)) {
            return ResponseEntity.notFound().build();
        }
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        String nonce = Base64.getEncoder().encodeToString(bytes);
        return ResponseEntity.ok()
                .contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8))
                .cacheControl(CacheControl.noStore())
                .header("Content-Security-Policy", csp(nonce))
                .header("X-Content-Type-Options", "nosniff")
                .header("Referrer-Policy", "no-referrer")
                .header("X-Frame-Options", "DENY")
                .header("Permissions-Policy", "camera=(), microphone=(), geolocation=()")
                .body(template.replace("{{nonce}}", nonce));
    }

    /**
     * Siempre la misma respuesta, al momento, sea o no el correo de un negocio: lo que se hace con él (buscarlo, los
     * topes, mandar el correo) va en segundo plano, así ni la respuesta ni lo que tarda dicen si ese correo es de
     * alguien.
     */
    @PostMapping(path = "/enlace", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> link(HttpServletRequest request) throws IOException {
        if (!rightHost(request)) {
            return ResponseEntity.notFound().build();
        }
        PanelBodies.Link body = read(request, PanelBodies.Link.class);
        if (body == null || body.correo() == null || !EMAIL.matcher(body.correo().strip()).matches()) {
            return ResponseEntity.badRequest().build();
        }
        Optional<String> panelUrl = panelUrl(request);
        if (panelUrl.isEmpty()) {
            return json(HttpStatus.SERVICE_UNAVAILABLE, Map.of("estado", "error"));
        }
        panel.requestLink(body.correo(), panelUrl.get(), ClientIp.of(request));
        return json(HttpStatus.OK, Map.of("estado", "ok"));
    }

    @PostMapping(path = "/sesion", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> session(HttpServletRequest request) throws IOException {
        if (!rightHost(request)) {
            return ResponseEntity.notFound().build();
        }
        PanelBodies.Session body = read(request, PanelBodies.Session.class);
        if (body == null || body.enlace() == null || !TOKEN.matcher(body.enlace()).matches()) {
            return ResponseEntity.badRequest().build();
        }
        PanelService.Exchange exchange = panel.exchange(body.enlace());
        if (exchange.session() == null) {
            return json(HttpStatus.UNAUTHORIZED, Map.of("estado", exchange.result().wire()));
        }
        return json(HttpStatus.OK, obj("estado", "ok", "sesion", exchange.session(), "caduca", exchange.expiresAt().toString()));
    }

    // ------------------------------------------------------------------------------------------ la API

    @GetMapping(path = "/api/resumen", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> summary(HttpServletRequest request) {
        return withSession(request, business -> {
            PanelService.Summary s = panel.summary(business);
            List<Map<String, Object>> professionals = new ArrayList<>();
            for (Professional p : s.professionals()) {
                professionals.add(obj("id", p.id(), "nombre", p.displayName().orElse("")));
            }
            return ok(obj("negocio", s.name(), "agenda", s.agenda(), "profesionales", professionals,
                    "callado_hasta", local(s.pausedUntil()), "hoy", s.today().toString(), "zona", panel.zone().getId(),
                    "whatsapp_app", business.whatsappApp()));
        });
    }

    @GetMapping(path = "/api/citas", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> appointments(HttpServletRequest request,
            @RequestParam(name = "desde", required = false) String from, @RequestParam(name = "hasta", required = false) String to) {
        return withSession(request, business -> {
            PanelService.Agenda agenda = panel.agenda(business, date(from), date(to));
            Optional<AgendaSettings> settings = business.agendaSettings();
            List<Map<String, Object>> appointments = new ArrayList<>();
            for (ListedAppointment listed : agenda.appointments()) {
                appointments.add(obj("id", listed.appointment().id(),
                        "profesional", listed.appointment().professional(),
                        "servicio", settings.flatMap(a -> a.service(listed.appointment().service()))
                                .map(BookableService::name).orElse(listed.appointment().service()),
                        "inicio", local(listed.appointment().interval().start()),
                        "fin", local(listed.appointment().interval().end()),
                        "cliente", listed.hint()));
            }
            List<Map<String, Object>> blocks = new ArrayList<>();
            for (AgendaBlock block : agenda.blocks()) {
                blocks.add(block(block));
            }
            return ok(obj("citas", appointments, "bloqueos", blocks));
        });
    }

    /** Todos los bloqueos pendientes, sin depender del tramo de las citas: lo que enseña la lista del panel. */
    @GetMapping(path = "/api/bloqueos", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> blocks(HttpServletRequest request) {
        return withSession(request, business -> {
            List<Map<String, Object>> blocks = new ArrayList<>();
            for (AgendaBlock block : panel.blocks(business)) {
                blocks.add(block(block));
            }
            return ok(obj("bloqueos", blocks));
        });
    }

    @PostMapping(path = "/api/bloqueos", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> block(HttpServletRequest request) {
        return withSession(request, business -> {
            PanelBodies.Block body = read(request, PanelBodies.Block.class);
            if (body == null) {
                return ResponseEntity.badRequest().build();
            }
            AgendaBlock created = panel.block(business, body.profesional(), dateTime(body.desde()), dateTime(body.hasta()),
                    reason(body.motivo()));
            return json(HttpStatus.CREATED, block(created));
        });
    }

    @DeleteMapping(path = "/api/bloqueos/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> unblock(HttpServletRequest request, @PathVariable("id") String id) {
        return withSession(request, business -> panel.unblock(business, id) ? ok(Map.of("estado", "ok")) : notFound());
    }

    @PostMapping(path = "/api/asistente", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> assistant(HttpServletRequest request) {
        return withSession(request, business -> {
            PanelBodies.Assistant body = read(request, PanelBodies.Assistant.class);
            if (body == null) {
                return ResponseEntity.badRequest().build();
            }
            if (Boolean.TRUE.equals(body.activo())) {
                panel.resume(business);
                return ok(obj("estado", "ok", "callado_hasta", null));
            }
            Instant until = panel.silence(business, dateTime(body.calladoHasta()));
            return ok(obj("estado", "ok", "callado_hasta", local(until)));
        });
    }

    @GetMapping(path = "/api/excluidos", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> excluded(HttpServletRequest request) {
        return withSession(request, business -> {
            List<Map<String, Object>> list = new ArrayList<>();
            for (ExcludedContact contact : panel.excluded(business)) {
                list.add(excluded(contact));
            }
            return ok(obj("excluidos", list));
        });
    }

    @PostMapping(path = "/api/excluidos", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> exclude(HttpServletRequest request) {
        return withSession(request, business -> {
            PanelBodies.Exclude body = read(request, PanelBodies.Exclude.class);
            if (body == null) {
                return ResponseEntity.badRequest().build();
            }
            return json(HttpStatus.CREATED, excluded(panel.exclude(business, body.telefono())));
        });
    }

    @DeleteMapping(path = "/api/excluidos/{contacto}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> readmit(HttpServletRequest request, @PathVariable("contacto") String contact) {
        return withSession(request, business -> panel.readmit(business, contact) ? ok(Map.of("estado", "ok")) : notFound());
    }

    @GetMapping(path = "/api/consultas", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> questions(HttpServletRequest request) {
        return withSession(request, business -> {
            List<Map<String, Object>> list = new ArrayList<>();
            for (PanelService.QuestionView q : panel.questions(business)) {
                list.add(obj("id", q.id(), "hora", local(q.askedAt()), "cliente", q.hint(), "pregunta", q.question(),
                        "contestable", q.answerable()));
            }
            return ok(obj("consultas", list));
        });
    }

    @PostMapping(path = "/api/consultas/{id}/respuesta", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> answer(HttpServletRequest request, @PathVariable("id") String id) {
        return withSession(request, business -> {
            PanelBodies.Answer body = read(request, PanelBodies.Answer.class);
            if (body == null) {
                return ResponseEntity.badRequest().build();
            }
            PanelService.Answered answered = panel.answer(business, id, body.texto(), Boolean.TRUE.equals(body.aprender()),
                    body.pregunta());
            return ok(obj("estado", "ok", "aprendida", answered.learned()));
        });
    }

    @GetMapping(path = "/api/aprendidas", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> learned(HttpServletRequest request) {
        return withSession(request, business -> {
            List<Map<String, Object>> list = new ArrayList<>();
            for (LearnedAnswer answer : panel.learned(business)) {
                list.add(learned(answer));
            }
            return ok(obj("aprendidas", list));
        });
    }

    @PostMapping(path = "/api/aprendidas", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> learn(HttpServletRequest request) {
        return withSession(request, business -> {
            PanelBodies.Learned body = read(request, PanelBodies.Learned.class);
            if (body == null) {
                return ResponseEntity.badRequest().build();
            }
            return json(HttpStatus.CREATED, learned(panel.learn(business, body.pregunta(), body.respuesta())));
        });
    }

    @DeleteMapping(path = "/api/aprendidas/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> forget(HttpServletRequest request, @PathVariable("id") String id) {
        return withSession(request, business -> panel.forget(business, id) ? ok(Map.of("estado", "ok")) : notFound());
    }

    // ------------------------------------------------------------------------------------------ ayudas

    /** La CSP de la página: solo lo suyo (con nonce) y sus propias llamadas. Nada de terceros. */
    static String csp(String nonce) {
        return "default-src 'none'; "
                + "script-src 'nonce-" + nonce + "'; "
                + "style-src 'nonce-" + nonce + "'; "
                + "connect-src 'self'; "
                + "img-src 'self' data:; "
                + "base-uri 'none'; form-action 'none'; frame-ancestors 'none'";
    }

    /** Una llamada de la API con el negocio de la sesión. */
    @FunctionalInterface
    private interface Action {
        ResponseEntity<Map<String, Object>> apply(Business business) throws IOException;
    }

    /** Lo que llama a la API: comprueba el host y la sesión, y traduce los motivos y los fallos. */
    private ResponseEntity<Map<String, Object>> withSession(HttpServletRequest request, Action action) {
        if (!rightHost(request)) {
            return ResponseEntity.notFound().build();
        }
        Optional<PanelSession> session = bearer(request).flatMap(panel::authenticate);
        if (session.isEmpty()) {
            return json(HttpStatus.UNAUTHORIZED, Map.of("estado", "sesion"));
        }
        try {
            return action.apply(session.get().business());
        } catch (PanelException e) {
            return json(HttpStatus.BAD_REQUEST, Map.of("motivo", e.problem().name().toLowerCase(Locale.ROOT)));
        } catch (IOException e) {
            return ResponseEntity.badRequest().build();
        } catch (RuntimeException e) {
            // Ya registrado donde falló, sin datos.
            log.error("Error en el panel: {}", SafeErrors.describe(e));
            return json(HttpStatus.SERVICE_UNAVAILABLE, Map.of("motivo", "error"));
        }
    }

    private static Optional<String> bearer(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return Optional.empty();
        }
        String token = header.substring(7).strip();
        return TOKEN.matcher(token).matches() ? Optional.of(token) : Optional.empty();
    }

    private boolean rightHost(HttpServletRequest request) {
        if (settings.host() == null) {
            return true;
        }
        return requestHost(request).filter(settings.host()::equals).isPresent();
    }

    /** El host de la petición, en minúsculas y sin puerto. */
    private static Optional<String> requestHost(HttpServletRequest request) {
        String host = request.getHeader("Host");
        if (host == null) {
            return Optional.empty();
        }
        int port = host.lastIndexOf(':');
        return Optional.of((port > 0 ? host.substring(0, port) : host).toLowerCase(Locale.ROOT));
    }

    /**
     * Dónde apunta el enlace del correo, sin el token: la dirección pública del panel si este entorno la tiene; si
     * no, «/panel» en el host fijo o, sin él, en el de la petición si tiene forma de dominio.
     */
    private Optional<String> panelUrl(HttpServletRequest request) {
        if (settings.publicUrl() != null) {
            return Optional.of(settings.publicUrl());
        }
        Optional<String> host = settings.host() != null ? Optional.of(settings.host())
                : requestHost(request).filter(PanelSettings::validHost);
        return host.map(h -> "https://" + h + "/panel");
    }

    private static LocalDate date(String value) {
        try {
            return value == null ? null : LocalDate.parse(value.strip());
        } catch (DateTimeParseException e) {
            throw new PanelException(PanelService.Problem.FECHAS);
        }
    }

    private static LocalDateTime dateTime(String value) {
        try {
            return value == null ? null : LocalDateTime.parse(value.strip());
        } catch (DateTimeParseException e) {
            throw new PanelException(PanelService.Problem.TRAMO);
        }
    }

    private static AgendaBlock.Reason reason(String value) {
        try {
            return value == null ? null : AgendaBlock.Reason.valueOf(value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new PanelException(PanelService.Problem.TRAMO);
        }
    }

    /** La hora del negocio, sin zona («2026-10-28T11:00»): lo que entiende la página. */
    private String local(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, panel.zone()).toString();
    }

    private Map<String, Object> block(AgendaBlock block) {
        return obj("id", block.id(), "profesional", block.professional(), "inicio", local(block.interval().start()),
                "fin", local(block.interval().end()), "motivo", block.reason().name().toLowerCase(Locale.ROOT));
    }

    private Map<String, Object> excluded(ExcludedContact contact) {
        return obj("contacto", contact.contact().value(), "cifras", contact.hint(), "desde", local(contact.since()));
    }

    private Map<String, Object> learned(LearnedAnswer answer) {
        return obj("id", answer.id(), "pregunta", answer.question(), "respuesta", answer.answer(), "fecha", local(answer.at()));
    }

    /** Un objeto JSON que admite valores nulos, en el orden dado. */
    private static Map<String, Object> obj(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    private static ResponseEntity<Map<String, Object>> ok(Map<String, Object> body) {
        return json(HttpStatus.OK, body);
    }

    private static ResponseEntity<Map<String, Object>> notFound() {
        return json(HttpStatus.NOT_FOUND, Map.of("motivo", "no_existe"));
    }

    /** Las respuestas JSON del panel, sin caché. */
    private static ResponseEntity<Map<String, Object>> json(HttpStatus status, Map<String, Object> body) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
    }

    /** El cuerpo, acotado y como JSON; null si no vale (400). */
    private <T> T read(HttpServletRequest request, Class<T> type) throws IOException {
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
            return jsonMapper.readValue(body, type);
        } catch (JacksonException e) {
            return null;
        }
    }

    private static String loadTemplate() {
        try (InputStream in = PanelController.class.getResourceAsStream("/panel/panel.html")) {
            if (in == null) {
                throw new IllegalStateException("Falta la página del panel (panel/panel.html)");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("No se ha podido leer la página del panel", e);
        }
    }
}
