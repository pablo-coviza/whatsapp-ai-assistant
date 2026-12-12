package com.pablocoviza.assistant.driving.signup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pablocoviza.assistant.application.port.in.SignupUseCase;
import com.pablocoviza.assistant.application.settings.SignupSettings;
import com.pablocoviza.assistant.domain.model.BusinessId;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * Con un host configurado («alta.<dominio>»), la página solo existe en ese host; en cualquier otro, 404. Y el aviso de
 * que la ventana de Meta se cerró: solo pasa lo que tiene la forma de un paso y de un código, y nada de lo demás.
 */
class SignupControllerTest {

    private static final String GOOD = "v1.barberia-centro.ES.1.AAAAAAAAAAA.firmabuena-1234567890";
    private static final String USED = "v1.barberia-centro.ES.1.AAAAAAAAAAA.firmausada-1234567890";
    private static final SignupSettings SETTINGS = new SignupSettings("1000000000000001", "123456789012345", "v26.0", null);

    /** Lo que le llega al caso de uso desde /alta/aviso: invitación, paso y código. */
    private final List<Warning> warnings = new ArrayList<>();

    private record Warning(String invitation, String step, Integer error) {
    }

    private final SignupUseCase signup = new SignupUseCase() {
        @Override
        public Check check(String invitation) {
            return new Check(new BusinessId("barberia-centro"), null);
        }

        @Override
        public Outcome complete(String invitation, String code, String wabaIdHint, String phoneNumberIdHint) {
            return new Outcome.Done(new BusinessId("barberia-centro"), true, null);
        }

        @Override
        public Check windowClosed(String invitation, String step, Integer errorId) {
            warnings.add(new Warning(invitation, step, errorId));
            return invitation.equals(USED) ? new Check(null, Problem.INVITACION_USADA) : new Check(new BusinessId("barberia-centro"), null);
        }
    };

    @Test
    void conHostSoloContestaEnEseHost() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new SignupController(signup,
                new SignupSettings("1000000000000001", "123456789012345", "v26.0", "alta.example.com"))).build();

        mvc.perform(get("/alta").header("Host", "alta.example.com")).andExpect(status().isOk());
        mvc.perform(get("/alta").header("Host", "ALTA.example.com:443")).andExpect(status().isOk());
        mvc.perform(get("/alta").header("Host", "wa-entrada-abc.run.example")).andExpect(status().isNotFound());
        mvc.perform(post("/alta/comprobar").header("Host", "otro.example.com").contentType(MediaType.APPLICATION_JSON)
                .content("{\"invitacion\":\"v1.barberia-centro.ES.1.AAAAAAAAAAA.x\"}")).andExpect(status().isNotFound());
        mvc.perform(post("/alta/canje").header("Host", "otro.example.com").contentType(MediaType.APPLICATION_JSON)
                .content("{\"invitacion\":\"v1.barberia-centro.ES.1.AAAAAAAAAAA.x\",\"code\":\"AQB\"}")).andExpect(status().isNotFound());
        mvc.perform(post("/alta/aviso").header("Host", "otro.example.com").contentType(MediaType.APPLICATION_JSON)
                .content("{\"invitacion\":\"" + GOOD + "\",\"error\":2655111}")).andExpect(status().isNotFound());
        mvc.perform(post("/alta/aviso").header("Host", "alta.example.com").contentType(MediaType.APPLICATION_JSON)
                .content("{\"invitacion\":\"" + GOOD + "\",\"error\":2655111}")).andExpect(status().isOk());
        assertThat(warnings).as("el de fuera de host no llega al caso de uso").hasSize(1);
    }

    @Test
    void sinHostContestaEnCualquiera() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new SignupController(signup,
                new SignupSettings("1000000000000001", "123456789012345", "v26.0", ""))).build();

        mvc.perform(get("/alta").header("Host", "wa-entrada-abc.run.example")).andExpect(status().isOk());
    }

    @Test
    void cadaPaginaLlevaUnNonceDistinto() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new SignupController(signup,
                new SignupSettings("1000000000000001", "123456789012345", "v26.0", null))).build();

        String first = mvc.perform(get("/alta")).andReturn().getResponse().getHeader("Content-Security-Policy");
        String second = mvc.perform(get("/alta")).andReturn().getResponse().getHeader("Content-Security-Policy");

        assertThat(first).isNotEqualTo(second).contains("'nonce-");
    }

    @Test
    void elAvisoDeLaVentanaCerradaContestaOkYPasaElPasoYElCodigo() throws Exception {
        MockMvc mvc = mvc();

        var response = mvc.perform(post("/alta/aviso").contentType(MediaType.APPLICATION_JSON)
                .content("{\"invitacion\":\"" + GOOD + "\",\"paso\":\"PHONE_NUMBER_SETUP\",\"error\":2655111}"))
                .andExpect(status().isOk()).andReturn().getResponse();

        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo("{\"estado\":\"ok\"}");
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        assertThat(response.getHeader("Set-Cookie")).isNull();
        assertThat(warnings).containsExactly(new Warning(GOOD, "PHONE_NUMBER_SETUP", 2655111));
    }

    /** Sin paso ni código (el negocio cerró la ventana, o el SDK no dijo nada) también vale; lo que sobra se ignora. */
    @Test
    void elAvisoSinPasoNiCodigoVale() throws Exception {
        MockMvc mvc = mvc();

        mvc.perform(post("/alta/aviso").contentType(MediaType.APPLICATION_JSON)
                .content("{\"invitacion\":\"" + GOOD + "\"}")).andExpect(status().isOk());
        mvc.perform(post("/alta/aviso").contentType(MediaType.APPLICATION_JSON)
                .content("{\"invitacion\":\"" + GOOD + "\",\"paso\":null,\"error\":null,\"error_message\":\"texto libre\"}"))
                .andExpect(status().isOk());

        assertThat(warnings).containsExactly(new Warning(GOOD, null, null), new Warning(GOOD, null, null));
    }

    @Test
    void elAvisoConUnaInvitacionQueNoValeDa422ConElProblema() throws Exception {
        var response = mvc().perform(post("/alta/aviso").contentType(MediaType.APPLICATION_JSON)
                .content("{\"invitacion\":\"" + USED + "\",\"error\":100}"))
                .andExpect(status().is(422)).andReturn().getResponse();

        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo("{\"estado\":\"invitacion_usada\"}");
    }

    @Test
    void elAvisoQueNoTieneLaFormaCorrectaDa400SinLlegarAlCasoDeUso() throws Exception {
        MockMvc mvc = mvc();
        String inv = "\"invitacion\":\"" + GOOD + "\"";
        List<String> bodies = List.of(
                "{" + inv + ",\"paso\":\"phone_number_setup\"}",
                "{" + inv + ",\"paso\":\"PHONE NUMBER\"}",
                "{" + inv + ",\"paso\":\"PASO<script>\"}",
                "{" + inv + ",\"paso\":\"\"}",
                "{" + inv + ",\"paso\":\"" + "A".repeat(65) + "\"}",
                "{" + inv + ",\"error\":-1}",
                "{" + inv + ",\"error\":100000000}",
                "{" + inv + ",\"error\":99999999999}",
                "{" + inv + ",\"error\":\"no es un número\"}",
                "{\"paso\":\"PASO\",\"error\":1}",
                "{\"invitacion\":\"corta\"}",
                "{\"invitacion\":\"" + "a".repeat(301) + "\"}",
                "no es json",
                "{" + inv + ",\"paso\":\"" + "A".repeat(9000) + "\"}");

        for (String body : bodies) {
            mvc.perform(post("/alta/aviso").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        assertThat(warnings).isEmpty();

        // Los límites de verdad sí valen.
        mvc.perform(post("/alta/aviso").contentType(MediaType.APPLICATION_JSON)
                .content("{" + inv + ",\"paso\":\"" + "A".repeat(64) + "\",\"error\":0}")).andExpect(status().isOk());
        mvc.perform(post("/alta/aviso").contentType(MediaType.APPLICATION_JSON)
                .content("{" + inv + ",\"error\":99999999}")).andExpect(status().isOk());
        assertThat(warnings).hasSize(2);
    }

    /** La página tiene los textos nuevos, manda el aviso a la ruta nueva, y la CSP sigue sin dejar salir a nadie más. */
    @Test
    void laPaginaTraeLosTextosNuevosYMandaElAvisoAlMismoOrigen() throws Exception {
        var response = mvc().perform(get("/alta")).andExpect(status().isOk()).andReturn().getResponse();

        String html = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("error_meta", "numero_de_otro_negocio", "/alta/aviso", "Meta no ha dejado terminar (código {codigo})",
                "Ese número ya está conectado a otro negocio. Escríbele a Pablo.", "credentials: 'omit'");
        assertThat(html).as("el texto libre del SDK ni se lee").doesNotContain("error_message", "error_user_msg");
        assertThat(response.getHeader("Content-Security-Policy"))
                .contains("connect-src 'self' https://www.facebook.com https://web.facebook.com https://graph.facebook.com;");
    }

    /**
     * Lo que vio el negocio en la primera alta real (22/11/2026): Meta no pide un código, manda a la app un mensaje con
     * un botón (o enseña un QR), y el alta son unos diez minutos del negocio, no dos.
     */
    @Test
    void laPaginaCuentaElAltaComoEsDeVerdad() throws Exception {
        String html = mvc().perform(get("/alta")).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);

        assertThat(html).contains("<p class=\"entradilla\">Son unos diez minutos. ",
                "<li>En tu app de WhatsApp Business te llega un mensaje de Meta con un botón para conectar (o escaneas un QR"
                        + " que sale en la ventana).</li>");
        assertThat(html).doesNotContain("dos minutos", "te pedirá un código", "¡", "—");
    }

    /**
     * Gmail mandó a spam avisos del asistente (visto el 22/11/2026 en el correo de Pablo): la página le dice al negocio
     * desde qué dirección le llegan y qué hacer si el primero cae en spam, como último paso de «Qué va a pasar».
     */
    @Test
    void laPaginaAvisaDeQueElPrimerCorreoPuedeCaerEnSpam() throws Exception {
        String html = mvc().perform(get("/alta")).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);

        String paso = "<li>Los avisos del asistente te llegan por correo desde avisos@avisos.pablocoviza.com. Si el primero"
                + " cae en spam, márcalo como «No es spam» y los demás te llegarán bien.</li>";
        assertThat(html).contains("<li>Cuando termine, aquí verás «Listo». Pablo acaba de configurarlo y te escribe.</li>\n"
                + "      " + paso + "\n    </ol>");
    }

    private MockMvc mvc() {
        return MockMvcBuilders.standaloneSetup(new SignupController(signup, SETTINGS)).build();
    }
}
