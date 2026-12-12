package com.pablocoviza.assistant.driving.panel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pablocoviza.assistant.application.service.BusinessControls;
import com.pablocoviza.assistant.application.service.Pseudonymizer;
import com.pablocoviza.assistant.application.service.panel.PanelLinks;
import com.pablocoviza.assistant.application.service.panel.PanelService;
import com.pablocoviza.assistant.application.settings.ConversationSettings;
import com.pablocoviza.assistant.application.settings.PanelSettings;
import com.pablocoviza.assistant.domain.agenda.AgendaCustomer;
import com.pablocoviza.assistant.domain.agenda.Interval;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.ConversationTurn;
import com.pablocoviza.assistant.domain.model.PendingQuestion;
import com.pablocoviza.assistant.driven.memory.ConfiguredBusinessRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryAgenda;
import com.pablocoviza.assistant.driven.memory.InMemoryContactActivityRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryContactPauseRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryConversationRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryUsageRepository;
import com.pablocoviza.assistant.support.AgendaFixtures;
import com.pablocoviza.assistant.support.FakeTelemetry;
import com.pablocoviza.assistant.support.MutableClock;
import com.pablocoviza.assistant.support.TestControls;
import com.pablocoviza.assistant.support.TestPrivacyKeys;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * El panel por HTTP (docs/panel-negocio.md, 2 y 3): la página con su CSP y su nonce, el enlace y la sesión, 401 sin
 * cabecera o con una sesión caducada o de otra forma, 400 con cuerpos malos y el host. El servicio es el de verdad
 * con todo en memoria: lo que hace cada acción lo prueba PanelServiceTest.
 */
class PanelControllerTest {

    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    private static final Business CENTRO = new Business(AgendaFixtures.CENTRO, "Barbería Centro", AgendaFixtures.PHONE_NUMBER_ID,
            "Eres el asistente de Barbería Centro.", "Ahora mismo no te puedo contestar bien.", "negocio@example.com", null,
            AgendaFixtures.barberiaCentro());
    private static final ContactId PHONE = new ContactId("34600000001");
    private static final Pattern LINK = Pattern.compile("/panel#(p1\\.[A-Za-z0-9._-]+)");

    private final MutableClock clock = new MutableClock(Instant.parse("2026-10-26T08:00:00Z"), MADRID);
    private final PanelLinks links = new PanelLinks(TestPrivacyKeys.key(7));
    private final InMemoryAgenda agenda = new InMemoryAgenda(clock);
    private final BusinessControls controls = TestControls.inMemory(clock);
    private final InMemoryContactActivityRepository activity = new InMemoryContactActivityRepository();
    private final InMemoryConversationRepository conversations = new InMemoryConversationRepository(clock);
    private final Pseudonymizer pseudonymizer = TestPrivacyKeys.pseudonymizer(CENTRO.id());
    private final ContactPseudonym lucia = pseudonymizer.pseudonymOf(CENTRO.id(), PHONE);
    private final List<String> mails = new ArrayList<>();
    private final List<String> sent = new ArrayList<>();
    private final PanelService panel = panel(CENTRO);
    private MockMvc mvc = MockMvcBuilders.standaloneSetup(new PanelController(panel, new PanelSettings(null))).build();

    /** El panel de ese negocio, con todo en memoria. */
    private MockMvc mvc(Business business) {
        return MockMvcBuilders.standaloneSetup(new PanelController(panel(business), new PanelSettings(null))).build();
    }

    private PanelService panel(Business business) {
        return new PanelService(new ConfiguredBusinessRepository(List.of(business)), links,
                new InMemoryUsageRepository(), (b, to, subject, text) -> mails.add(text), agenda, controls,
                new InMemoryContactPauseRepository(), activity, (b, to, text) -> {
                    sent.add(text);
                    return Optional.of("wamid.salida." + sent.size());
                }, pseudonymizer, conversations, new ConversationSettings(Duration.ofHours(24), 8, 600), new FakeTelemetry(),
                clock, MADRID, Runnable::run);
    }

    @Test
    void laPaginaVaSinTercerosYConUnNonceDistintoCadaVez() throws Exception {
        MvcResult first = mvc.perform(get("/panel")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andReturn();
        String csp = first.getResponse().getHeader("Content-Security-Policy");
        String second = mvc.perform(get("/panel")).andReturn().getResponse().getHeader("Content-Security-Policy");

        assertThat(csp).startsWith("default-src 'none'; script-src 'nonce-").contains("connect-src 'self'", "frame-ancestors 'none'")
                .doesNotContain("http").isNotEqualTo(second);
        String nonce = csp.substring(csp.indexOf("'nonce-") + 7, csp.indexOf("'", csp.indexOf("'nonce-") + 7));
        assertThat(first.getResponse().getContentAsString()).contains("<script nonce=\"" + nonce + "\">", "<style nonce=\"" + nonce + "\">")
                .doesNotContain("{{nonce}}", "https://");
    }

    @Test
    void elEnlaceSePideConElCorreoYSeCanjeaPorUnaSesion() throws Exception {
        mvc.perform(post("/panel/enlace").header("Host", "wa-entrada-abc.run.example").contentType(MediaType.APPLICATION_JSON)
                .content("{\"correo\":\"nadie@example.com\"}")).andExpect(status().isOk()).andExpect(content().json("{\"estado\":\"ok\"}"));
        assertThat(mails).as("la respuesta es la misma, pero no hay correo").isEmpty();
        mvc.perform(post("/panel/enlace").contentType(MediaType.APPLICATION_JSON).content("{\"correo\":\"sin arroba\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/panel/enlace").contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isBadRequest());
        mvc.perform(post("/panel/enlace").contentType(MediaType.APPLICATION_JSON).content("no es json")).andExpect(status().isBadRequest());

        String link = link();
        assertThat(mails.getLast()).contains("https://wa-entrada-abc.run.example/panel#p1.barberia-centro.");
        mvc.perform(post("/panel/sesion").contentType(MediaType.APPLICATION_JSON).content("{\"enlace\":\"" + link + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("ok"))
                .andExpect(jsonPath("$.sesion").value(org.hamcrest.Matchers.startsWith("s1.barberia-centro.")))
                .andExpect(jsonPath("$.caduca").value("2026-10-26T16:00:00Z"));
        mvc.perform(post("/panel/sesion").contentType(MediaType.APPLICATION_JSON).content("{\"enlace\":\"" + link + "\"}"))
                .andExpect(status().isUnauthorized()).andExpect(content().json("{\"estado\":\"usado\"}"));
        mvc.perform(post("/panel/sesion").contentType(MediaType.APPLICATION_JSON)
                .content("{\"enlace\":\"p1.barberia-centro.1762000000.AAAAAAAAAAA.AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA\"}"))
                .andExpect(status().isUnauthorized()).andExpect(content().json("{\"estado\":\"rechazado\"}"));
        mvc.perform(post("/panel/sesion").contentType(MediaType.APPLICATION_JSON).content("{\"enlace\":\"corto\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void laApiExigeLaSesionEnAuthorization() throws Exception {
        String session = session();
        String link = links.link(CENTRO.id(), clock.instant().plusSeconds(600));

        mvc.perform(get("/panel/api/resumen")).andExpect(status().isUnauthorized()).andExpect(content().json("{\"estado\":\"sesion\"}"));
        // Un enlace no vale como sesión, y sin «Bearer» tampoco.
        mvc.perform(get("/panel/api/resumen").header("Authorization", "Bearer " + link)).andExpect(status().isUnauthorized());
        mvc.perform(get("/panel/api/resumen").header("Authorization", session)).andExpect(status().isUnauthorized());
        mvc.perform(get("/panel/api/resumen").header("Authorization", "Bearer " + session.replace("barberia-centro", "barberia-centr")))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/panel/api/resumen").header("Authorization", "Bearer " + session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.negocio").value("Barbería Centro"))
                .andExpect(jsonPath("$.agenda").value(true))
                .andExpect(jsonPath("$.profesionales[0].id").value("p01"))
                .andExpect(jsonPath("$.callado_hasta").isEmpty())
                .andExpect(jsonPath("$.hoy").value("2026-10-26"))
                .andExpect(jsonPath("$.zona").value("Europe/Madrid"))
                .andExpect(jsonPath("$.whatsapp_app").value(false));
        // Caducada a las 8 horas.
        clock.advance(Duration.ofHours(8));
        mvc.perform(get("/panel/api/resumen").header("Authorization", "Bearer " + session)).andExpect(status().isUnauthorized());
    }

    /**
     * La página sabe si el negocio tiene la app de WhatsApp (whatsapp-app en su ficha), para no mandarle a ella si no la
     * tiene (21/11/2026).
     */
    @Test
    void elResumenDiceSiElNegocioTieneApp() throws Exception {
        mvc = mvc(new Business(CENTRO.id(), CENTRO.name(), CENTRO.phoneNumberId(), CENTRO.instructions(), CENTRO.fallbackReply(), CENTRO.ownerEmail(),
                null, CENTRO.agenda(), null, null, null, null, true));
        String session = session();

        mvc.perform(get("/panel/api/resumen").header("Authorization", "Bearer " + session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.whatsapp_app").value(true));
    }

    @Test
    void lasCitasLosBloqueosYElAsistenteEnLaHoraDelNegocio() throws Exception {
        String session = session();
        agenda.book("cita-lucia", CENTRO.id(), "p01", "s01", new Interval(Instant.parse("2026-10-27T09:00:00Z"),
                Instant.parse("2026-10-27T09:30:00Z")), new AgendaCustomer(lucia, PHONE));

        mvc.perform(post("/panel/api/bloqueos").header("Authorization", "Bearer " + session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"profesional\":\"p01\",\"desde\":\"2026-10-27T16:00\",\"hasta\":\"2026-10-27T18:00\",\"motivo\":\"hueco\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.inicio").value("2026-10-27T16:00"))
                .andExpect(jsonPath("$.fin").value("2026-10-27T18:00"))
                .andExpect(jsonPath("$.motivo").value("hueco"));
        mvc.perform(post("/panel/api/bloqueos").header("Authorization", "Bearer " + session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"profesional\":\"p01\",\"desde\":\"ayer\",\"hasta\":\"2026-10-27T18:00\",\"motivo\":\"hueco\"}"))
                .andExpect(status().isBadRequest()).andExpect(content().json("{\"motivo\":\"tramo\"}"));
        mvc.perform(post("/panel/api/bloqueos").header("Authorization", "Bearer " + session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"profesional\":\"p01\",\"desde\":\"2026-10-27T16:00\",\"hasta\":\"2026-10-27T18:00\",\"motivo\":\"siesta\"}"))
                .andExpect(status().isBadRequest()).andExpect(content().json("{\"motivo\":\"tramo\"}"));
        mvc.perform(post("/panel/api/bloqueos").header("Authorization", "Bearer " + session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"profesional\":\"p09\",\"desde\":\"2026-10-27T16:00\",\"hasta\":\"2026-10-27T18:00\",\"motivo\":\"hueco\"}"))
                .andExpect(status().isBadRequest()).andExpect(content().json("{\"motivo\":\"profesional\"}"));

        MvcResult day = mvc.perform(get("/panel/api/citas").param("desde", "2026-10-27").param("hasta", "2026-10-27")
                .header("Authorization", "Bearer " + session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.citas[0].servicio").value("Corte caballero"))
                .andExpect(jsonPath("$.citas[0].inicio").value("2026-10-27T10:00"))
                .andExpect(jsonPath("$.citas[0].cliente").value("001"))
                .andExpect(jsonPath("$.bloqueos[0].profesional").value("p01"))
                .andReturn();
        assertThat(day.getResponse().getContentAsString()).doesNotContain(PHONE.phoneNumber(), lucia.value());
        String blockId = com.jayway.jsonpath.JsonPath.read(day.getResponse().getContentAsString(), "$.bloqueos[0].id");
        mvc.perform(get("/panel/api/bloqueos").header("Authorization", "Bearer " + session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bloqueos[0].id").value(blockId))
                .andExpect(jsonPath("$.bloqueos[0].motivo").value("hueco"))
                .andExpect(jsonPath("$.bloqueos.length()").value(1));
        mvc.perform(get("/panel/api/bloqueos")).andExpect(status().isUnauthorized());
        mvc.perform(get("/panel/api/citas").param("desde", "2026-10-27").param("hasta", "2026-12-27")
                .header("Authorization", "Bearer " + session)).andExpect(status().isBadRequest()).andExpect(content().json("{\"motivo\":\"fechas\"}"));
        mvc.perform(get("/panel/api/citas").param("desde", "martes").header("Authorization", "Bearer " + session))
                .andExpect(status().isBadRequest()).andExpect(content().json("{\"motivo\":\"fechas\"}"));
        mvc.perform(delete("/panel/api/bloqueos/" + blockId).header("Authorization", "Bearer " + session)).andExpect(status().isOk());
        mvc.perform(delete("/panel/api/bloqueos/" + blockId).header("Authorization", "Bearer " + session)).andExpect(status().isNotFound());

        mvc.perform(post("/panel/api/asistente").header("Authorization", "Bearer " + session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"callado_hasta\":\"2026-10-29T09:00\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.callado_hasta").value("2026-10-29T09:00"));
        mvc.perform(get("/panel/api/resumen").header("Authorization", "Bearer " + session))
                .andExpect(jsonPath("$.callado_hasta").value("2026-10-29T09:00"));
        mvc.perform(post("/panel/api/asistente").header("Authorization", "Bearer " + session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"activo\":true}")).andExpect(status().isOk()).andExpect(jsonPath("$.callado_hasta").isEmpty());
        mvc.perform(post("/panel/api/asistente").header("Authorization", "Bearer " + session).contentType(MediaType.APPLICATION_JSON)
                .content("{}")).andExpect(status().isBadRequest()).andExpect(content().json("{\"motivo\":\"tramo\"}"));
    }

    @Test
    void losExcluidosLasConsultasYLasAprendidas() throws Exception {
        String session = session();
        Instant askedAt = clock.instant().minus(Duration.ofHours(1));
        controls.questions().create(new PendingQuestion("consulta-1", CENTRO.id(), lucia, "001", PHONE, askedAt, PendingQuestion.Status.PENDIENTE));
        activity.touch(CENTRO.id(), lucia, askedAt);
        conversations.append(CENTRO.id(), lucia, List.of(new ConversationTurn(ConversationTurn.Speaker.CLIENTE, "¿Hacéis tatuajes?", askedAt)), 8,
                askedAt.minus(Duration.ofHours(24)), askedAt.plus(Duration.ofHours(24)));

        mvc.perform(post("/panel/api/excluidos").header("Authorization", "Bearer " + session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"telefono\":\"+34 600 00 00 01\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.cifras").value("001")).andExpect(jsonPath("$.contacto").value(lucia.value()));
        mvc.perform(post("/panel/api/excluidos").header("Authorization", "Bearer " + session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"telefono\":\"x\"}")).andExpect(status().isBadRequest()).andExpect(content().json("{\"motivo\":\"telefono\"}"));
        MvcResult excluded = mvc.perform(get("/panel/api/excluidos").header("Authorization", "Bearer " + session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.excluidos[0].cifras").value("001")).andReturn();
        assertThat(excluded.getResponse().getContentAsString()).doesNotContain(PHONE.phoneNumber());
        mvc.perform(delete("/panel/api/excluidos/" + lucia.value()).header("Authorization", "Bearer " + session)).andExpect(status().isOk());
        mvc.perform(delete("/panel/api/excluidos/" + lucia.value()).header("Authorization", "Bearer " + session)).andExpect(status().isNotFound());

        MvcResult questions = mvc.perform(get("/panel/api/consultas").header("Authorization", "Bearer " + session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.consultas[0].id").value("consulta-1"))
                .andExpect(jsonPath("$.consultas[0].hora").value("2026-10-26T08:00"))
                .andExpect(jsonPath("$.consultas[0].cliente").value("001"))
                .andExpect(jsonPath("$.consultas[0].pregunta").value("¿Hacéis tatuajes?"))
                .andExpect(jsonPath("$.consultas[0].contestable").value(true))
                .andReturn();
        assertThat(questions.getResponse().getContentAsString()).doesNotContain(PHONE.phoneNumber(), lucia.value());
        mvc.perform(post("/panel/api/consultas/consulta-1/respuesta").header("Authorization", "Bearer " + session)
                .contentType(MediaType.APPLICATION_JSON).content("{\"texto\":\"No, solo barbería.\",\"aprender\":true,\"pregunta\":\"¿Tatuajes?\"}"))
                .andExpect(status().isOk()).andExpect(content().json("{\"estado\":\"ok\",\"aprendida\":true}"));
        assertThat(sent).containsExactly("Barbería Centro te contesta:\n\nNo, solo barbería.");
        mvc.perform(post("/panel/api/consultas/consulta-1/respuesta").header("Authorization", "Bearer " + session)
                .contentType(MediaType.APPLICATION_JSON).content("{\"texto\":\"Otra vez\"}"))
                .andExpect(status().isBadRequest()).andExpect(content().json("{\"motivo\":\"ya_contestada\"}"));
        mvc.perform(post("/panel/api/consultas/no-existe-xx/respuesta").header("Authorization", "Bearer " + session)
                .contentType(MediaType.APPLICATION_JSON).content("{\"texto\":\"Hola\"}"))
                .andExpect(status().isBadRequest()).andExpect(content().json("{\"motivo\":\"no_existe\"}"));

        MvcResult learned = mvc.perform(get("/panel/api/aprendidas").header("Authorization", "Bearer " + session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.aprendidas[0].pregunta").value("¿Tatuajes?"))
                .andExpect(jsonPath("$.aprendidas[0].respuesta").value("No, solo barbería."))
                .andReturn();
        String learnedId = com.jayway.jsonpath.JsonPath.read(learned.getResponse().getContentAsString(), "$.aprendidas[0].id");
        mvc.perform(post("/panel/api/aprendidas").header("Authorization", "Bearer " + session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"pregunta\":\"¿Parking?\",\"respuesta\":\"Hay uno público a 50 m.\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.pregunta").value("¿Parking?"));
        mvc.perform(post("/panel/api/aprendidas").header("Authorization", "Bearer " + session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"pregunta\":\"\",\"respuesta\":\"x\"}")).andExpect(status().isBadRequest()).andExpect(content().json("{\"motivo\":\"texto\"}"));
        mvc.perform(delete("/panel/api/aprendidas/" + learnedId).header("Authorization", "Bearer " + session)).andExpect(status().isOk());
        mvc.perform(delete("/panel/api/aprendidas/" + learnedId).header("Authorization", "Bearer " + session)).andExpect(status().isNotFound());
    }

    @Test
    void unCuerpoDemasiadoGrandeEs400() throws Exception {
        String session = session();
        String big = "{\"texto\":\"" + "x".repeat(PanelController.MAX_BODY_BYTES) + "\"}";

        mvc.perform(post("/panel/api/consultas/consulta-1/respuesta").header("Authorization", "Bearer " + session)
                .contentType(MediaType.APPLICATION_JSON).content(big)).andExpect(status().isBadRequest());
        mvc.perform(post("/panel/enlace").contentType(MediaType.APPLICATION_JSON).content(big)).andExpect(status().isBadRequest());
    }

    @Test
    void conHostSoloContestaEnEseHostYElEnlaceVaAEl() throws Exception {
        MockMvc fixed = MockMvcBuilders.standaloneSetup(new PanelController(panel, new PanelSettings("panel.example.com"))).build();

        fixed.perform(get("/panel").header("Host", "panel.example.com")).andExpect(status().isOk());
        fixed.perform(get("/panel").header("Host", "PANEL.example.com:443")).andExpect(status().isOk());
        fixed.perform(get("/panel").header("Host", "wa-entrada-abc.run.example")).andExpect(status().isNotFound());
        fixed.perform(post("/panel/enlace").header("Host", "otro.example.com").contentType(MediaType.APPLICATION_JSON)
                .content("{\"correo\":\"negocio@example.com\"}")).andExpect(status().isNotFound());
        fixed.perform(get("/panel/api/resumen").header("Host", "otro.example.com")).andExpect(status().isNotFound());
        assertThat(mails).isEmpty();

        fixed.perform(post("/panel/enlace").header("Host", "wa-entrada-abc.run.example:443").contentType(MediaType.APPLICATION_JSON)
                .content("{\"correo\":\"negocio@example.com\"}")).andExpect(status().isNotFound());
        fixed.perform(post("/panel/enlace").header("Host", "panel.example.com").contentType(MediaType.APPLICATION_JSON)
                .content("{\"correo\":\"negocio@example.com\"}")).andExpect(status().isOk());
        assertThat(mails).singleElement().asString().contains("https://panel.example.com/panel#p1.");
    }

    /**
     * Con dirección pública (producción: pablocoviza.com/panel, que redirige a run.app), el enlace del correo va a
     * ella, se pida desde el host que se pida, y la página sigue contestando en run.app, que es a donde llega la
     * redirección.
     */
    @Test
    void conDireccionPublicaElEnlaceVaAEllaYLaPaginaSigueEnSuHost() throws Exception {
        MockMvc publico = MockMvcBuilders.standaloneSetup(
                new PanelController(panel, new PanelSettings(null, "https://pablocoviza.example/panel"))).build();

        publico.perform(get("/panel").header("Host", "wa-entrada-abc.run.example")).andExpect(status().isOk());
        publico.perform(post("/panel/enlace").header("Host", "wa-entrada-abc.run.example").contentType(MediaType.APPLICATION_JSON)
                .content("{\"correo\":\"negocio@example.com\"}")).andExpect(status().isOk());

        assertThat(mails).singleElement().asString().contains("\nhttps://pablocoviza.example/panel#p1.")
                .doesNotContain("run.app");
        Matcher matcher = LINK.matcher(mails.getFirst());
        assertThat(matcher.find()).isTrue();
        publico.perform(post("/panel/sesion").header("Host", "wa-entrada-abc.run.example").contentType(MediaType.APPLICATION_JSON)
                .content("{\"enlace\":\"" + matcher.group(1) + "\"}")).andExpect(status().isOk());
    }

    @Test
    void sinHostNiDominioEnLaPeticionNoHayEnlace() throws Exception {
        mvc.perform(post("/panel/enlace").header("Host", "localhost:8080").contentType(MediaType.APPLICATION_JSON)
                .content("{\"correo\":\"negocio@example.com\"}")).andExpect(status().isServiceUnavailable());
        assertThat(mails).isEmpty();
    }

    /** Pide el enlace con el correo del negocio y lo saca del correo. */
    private String link() throws Exception {
        mvc.perform(post("/panel/enlace").header("Host", "wa-entrada-abc.run.example").contentType(MediaType.APPLICATION_JSON)
                .content("{\"correo\":\"negocio@example.com\"}")).andExpect(status().isOk());
        Matcher matcher = LINK.matcher(mails.getLast());
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    private String session() throws Exception {
        MvcResult result = mvc.perform(post("/panel/sesion").contentType(MediaType.APPLICATION_JSON)
                .content("{\"enlace\":\"" + link() + "\"}")).andExpect(status().isOk()).andReturn();
        return com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.sesion");
    }

    static LocalDate tuesday() {
        return LocalDate.of(2026, 10, 27);
    }
}
