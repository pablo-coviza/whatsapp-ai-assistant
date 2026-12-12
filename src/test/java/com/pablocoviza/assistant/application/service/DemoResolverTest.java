package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.settings.DemoSettings;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.HandoffReason;
import com.pablocoviza.assistant.driven.memory.InMemoryDemoLinkRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryDemoProfileRepository;
import com.pablocoviza.assistant.support.AgendaFixtures;
import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Dónde se reconoce el código «DEMO-&lt;id&gt;» (docs/demo-por-contacto.md): solo o dentro de una frase, como lo deja
 * escrito el enlace («Hola, quiero ver mi demo: DEMO-…»), y qué no es un código. Y los textos de la demo por motivo.
 */
class DemoResolverTest {

    private final DemoResolver resolver = new DemoResolver(
            new DemoSettings(new BusinessId("barberia-norte"), Duration.ofDays(7), "Saludo", "Saludo con cita"),
            new DemoProfiles(new InMemoryDemoProfileRepository(), profile -> {
                throw new AssertionError("no hace falta leer ningún perfil");
            }, DemoSettings.DEFAULT_PROFILE_TTL, Clock.systemUTC()),
            new InMemoryDemoLinkRepository());

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            DEMO-peluqueria-lola                                              | peluqueria-lola
            demo-PELUQUERIA-lola                                              | peluqueria-lola
            Hola, quiero ver mi demo: DEMO-peluqueria-lola-k7q3x9             | peluqueria-lola-k7q3x9
            Me han dicho que escriba DEMO-peluqueria-lola para probar         | peluqueria-lola
            (DEMO-peluqueria-lola)                                            | peluqueria-lola
            DEMO-peluqueria-lola.                                             | peluqueria-lola
            ¿Demo-Lola?                                                       | lola
            demo-peluqueria-lola-k7q3x9-                                      | peluqueria-lola-k7q3x9
            DEMO-lola--otra                                                   | lola
            """)
    void elCodigoSeReconoceSoloODentroDeUnaFraseSinDistinguirMayusculas(String text, String id) {
        assertThat(resolver.codeIn(text)).contains(id);
    }

    @Test
    void conEspaciosYSaltosAlrededorTambien() {
        assertThat(resolver.codeIn("  demo-PELUQUERIA-lola \n")).contains("peluqueria-lola");
    }

    /** Con varios códigos vale el primero: el del enlace va al final de la frase, y nadie escribe dos. */
    @Test
    void conVariosCodigosValeElPrimero() {
        assertThat(resolver.codeIn("DEMO-peluqueria-lola y DEMO-barberia-sur")).contains("peluqueria-lola");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
        "midemo-lola", // pegado a una letra: no es el código
        "3demo-lola", // pegado a una cifra
        "demo-", // sin id
        "demo-1lola", // el id empieza por una letra
        "demo lola", // sin el guion
        "DEMOS-lola", // otra palabra
        "demo-l", // un id de una letra no es un perfil
        "demo-ñandu", // el id va en ASCII
        "Hola, quiero ver mi demo", // la frase del enlace sin el código
        "Quiero una demo de un asistente" // «demo» a secas
    })
    void loQueNoLlevaUnCodigoNoCuenta(String text) {
        assertThat(resolver.codeIn(text)).isEmpty();
    }

    @Test
    void unIdMasLargoQueUnPerfilNoCuenta() {
        String id36 = "a" + "b".repeat(35);
        assertThat(resolver.codeIn("demo-" + id36)).isEmpty();
        assertThat(resolver.codeIn("demo-a" + "b".repeat(34))).contains("a" + "b".repeat(34));
    }

    /** Un mensaje de WhatsApp mide 4.096 caracteres como mucho: lo más largo ni se mira. */
    @Test
    void unTextoMasLargoQueUnMensajeDeWhatsAppNiSeMira() {
        String relleno = "x".repeat(4096 - "DEMO-peluqueria-lola ".length());
        assertThat(resolver.codeIn("DEMO-peluqueria-lola " + relleno)).contains("peluqueria-lola");
        assertThat(resolver.codeIn("DEMO-peluqueria-lola " + relleno + "x")).isEmpty();
    }

    @Test
    void losTextosDeLaDemoVanPorMotivoYSinSignoDeExclamacionDeApertura() {
        // El saludo que invita a pedir una cita, solo para una demo con agenda (una autoescuela no la reserva).
        Business sinAgenda = new Business(new BusinessId("demo-autoescuela-sol"), "Autoescuela Sol", "1234567892",
                "Eres el asistente de Autoescuela Sol.", "Ahora no puedo contestarte.", null, null, null);
        Business conAgenda = new Business(new BusinessId("demo-peluqueria-lola"), "Peluquería Lola", "1234567892",
                "Eres el asistente de Peluquería Lola.", "Ahora no puedo contestarte.", null, null, AgendaFixtures.barberiaCentro());
        assertThat(resolver.greeting(sinAgenda)).isEqualTo("Saludo");
        assertThat(resolver.greeting(conAgenda)).isEqualTo("Saludo con cita");
        assertThat(resolver.unknownReply()).isEqualTo(DemoSettings.DEFAULT_UNKNOWN_REPLY);
        assertThat(resolver.handoffReply(HandoffReason.PERSONA)).isEqualTo(DemoSettings.DEFAULT_HANDOFF_REPLY);
        assertThat(resolver.handoffReply(HandoffReason.INSULTO)).isEqualTo(DemoSettings.DEFAULT_HANDOFF_REPLY);
        assertThat(resolver.handoffReply(HandoffReason.QUEJA)).isEqualTo(DemoSettings.DEFAULT_HANDOFF_REPLY_COMPLAINT);
        assertThat(resolver.handoffReply(HandoffReason.SALUD)).isEqualTo(DemoSettings.DEFAULT_HANDOFF_REPLY_HEALTH);
        for (HandoffReason reason : HandoffReason.values()) {
            assertThat(resolver.handoffReply(reason)).doesNotContain("¡").contains("Como es una demo, sigo aquí");
        }
        assertThat(resolver.unknownReply()).doesNotContain("¡").contains("Como es una demo, sigo aquí");
    }

    /** Un texto en blanco en application.yml deja el de aquí; uno escrito, con sus espacios de más quitados. */
    @Test
    void losTextosEnBlancoTomanElPorDefectoYLosEscritosSeRecortan() {
        DemoSettings settings = new DemoSettings(new BusinessId("barberia-norte"), Duration.ofDays(7), "Saludo", "Saludo",
                " ", "  Mi texto de persona  ", "", null, DemoSettings.DEFAULT_MONTHLY_BUDGET_EUR,
                DemoSettings.DEFAULT_TOTAL_MONTHLY_BUDGET_EUR, DemoSettings.DEFAULT_PROFILE_TTL);

        assertThat(settings.unknownReply()).isEqualTo(DemoSettings.DEFAULT_UNKNOWN_REPLY);
        assertThat(settings.handoffReply()).isEqualTo("Mi texto de persona");
        assertThat(settings.handoffReplyComplaint()).isEqualTo(DemoSettings.DEFAULT_HANDOFF_REPLY_COMPLAINT);
        assertThat(settings.handoffReplyHealth()).isEqualTo(DemoSettings.DEFAULT_HANDOFF_REPLY_HEALTH);
    }
}
