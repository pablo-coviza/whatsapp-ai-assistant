package com.pablocoviza.assistant.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.domain.agenda.BookableService;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.DemoProfile;
import com.pablocoviza.assistant.domain.model.MetaPayer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Del YAML de un perfil de demo al negocio virtual «demo-&lt;id&gt;» (docs/demo-por-contacto.md): las mismas validaciones
 * que una ficha al arrancar, lo forzado de la base y cada rechazo con su mensaje.
 */
class DemoBusinessFromYamlTest {

    private static final Path LOLA = Path.of("src/test/resources/demos/peluqueria-lola.yml");
    /** El negocio base, con su número, su cuenta de WhatsApp y el correo de Pablo (que la demo no hereda). */
    private static final Business BASE = new Business(new BusinessId("barberia-norte"), "Barbería Norte", "1234567892",
            "Eres el asistente de Barbería Norte.", "Fallback de la base", "owner@example.com", null, null, "ES",
            MetaPayer.PABLO, null, "100000000000999");
    private static final String MINIMAL = """
            assistant:
              businesses:
                - id: peluqueria-lola
                  name: Peluquería Lola
                  fallback-reply: "No te puedo contestar ahora."
                  instructions: |
                    Eres el asistente de Peluquería Lola.
            """;

    private final DemoBusinessFromYaml parser = new DemoBusinessFromYaml(BASE, Duration.ofHours(12), "prd",
            country -> Set.of("ES", "MX").contains(country));

    /** La hora de subida no cuenta para analizar la ficha (la caducidad es de DemoProfiles). */
    private static final Instant UPLOADED = Instant.parse("2026-11-05T10:00:00Z");

    private static DemoProfile profile(String yaml) {
        return new DemoProfile("peluqueria-lola", 1, yaml, UPLOADED);
    }

    private static String lola() throws IOException {
        return Files.readString(LOLA, StandardCharsets.UTF_8);
    }

    @Test
    void unPerfilConAgendaDaElNegocioVirtualConElNumeroYLaCuentaDeLaBase() throws IOException {
        Business business = parser.business(profile(lola()));

        assertThat(business.id()).isEqualTo(new BusinessId("demo-peluqueria-lola"));
        assertThat(business.name()).isEqualTo("Peluquería Lola");
        assertThat(business.phoneNumberId()).isEqualTo("1234567892");
        assertThat(business.wabaId()).isEqualTo("100000000000999");
        assertThat(business.metaPayer()).isEqualTo(MetaPayer.PABLO);
        assertThat(business.ownerEmail()).as("una demo no tiene correo ni panel, aunque la base lo tenga").isNull();
        assertThat(business.country()).isEqualTo("ES");
        assertThat(business.instructions()).startsWith("Eres el asistente de WhatsApp de Peluquería Lola");
        assertThat(business.silenceAfterBusinessReply()).isEqualTo(Duration.ofHours(12));
        assertThat(business.openingHours()).isPresent();
        assertThat(business.agendaSettings()).hasValueSatisfying(agenda -> {
            assertThat(agenda.services()).extracting(BookableService::name)
                    .containsExactly("Corte mujer", "Corte caballero", "Tinte", "Peinado");
            assertThat(agenda.reminders()).as("sin recordatorios").isNull();
            assertThat(agenda.hours()).containsKey(DayOfWeek.SATURDAY);
        });
    }

    /** La agenda de pruebas arranca en producción en una demo: el entorno del parser es prd. */
    @Test
    void laAgendaDePruebasValeEnProduccionPorqueLaDemoSeMarcaComoDemo() throws IOException {
        assertThat(parser.business(profile(lola())).agendaSettings()).isPresent();
    }

    @Test
    void unPerfilSinAgendaNiHorarioTambienValeYLoQueNoTraeTomaLosDefectos() {
        Business business = parser.business(profile(MINIMAL));

        assertThat(business.id().value()).isEqualTo("demo-peluqueria-lola");
        assertThat(business.agendaSettings()).isEmpty();
        assertThat(business.openingHours()).isEmpty();
        assertThat(business.country()).isEqualTo("ES");
        assertThat(business.phoneNumberId()).isEqualTo(BASE.phoneNumberId());
        assertThat(business.wabaId()).isEqualTo(BASE.wabaId());
        assertThat(business.metaPayer()).isEqualTo(MetaPayer.PABLO);
        assertThat(business.ownerEmail()).isNull();
        assertThat(business.silenceAfterBusinessReply()).isEqualTo(Duration.ofHours(12));
    }

    @Test
    void elSilencioDelPerfilManda() {
        Business business = parser.business(profile(MINIMAL.replace("  name:", "  silence-after-business-reply: 2h\n      name:")));

        assertThat(business.silenceAfterBusinessReply()).isEqualTo(Duration.ofHours(2));
    }

    @Test
    void elPaisDelPerfilSeUsaSiTieneTarifaDeMeta() {
        assertThat(parser.business(profile(MINIMAL.replace("  name:", "  country: mx\n      name:"))).country()).isEqualTo("MX");

        assertThatThrownBy(() -> parser.business(profile(MINIMAL.replace("  name:", "  country: fr\n      name:"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("peluqueria-lola")
                .hasMessageContaining("tarifa de Meta del país FR");
        assertThatThrownBy(() -> parser.business(profile(MINIMAL.replace("  name:", "  country: españa\n      name:"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("país");
    }

    @Test
    void rechazaUnIdDistintoDelDelPerfil() {
        assertThatThrownBy(() -> parser.business(new DemoProfile("barberia-sur", 1, MINIMAL, UPLOADED)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("barberia-sur").hasMessageContaining("id distinto");
        assertThatThrownBy(() -> parser.business(profile(MINIMAL.replace("- id: peluqueria-lola\n      name",
                "- name"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("id distinto");
    }

    @Test
    void rechazaLoQueEsDeLaBase() {
        assertRejected(MINIMAL.replace("  name:", "  phone-number-id: \"999\"\n      name:"), "phone-number-id", "número");
        assertRejected(MINIMAL.replace("  name:", "  owner-email: otro@example.com\n      name:"), "owner-email", "correo");
        assertRejected(MINIMAL.replace("  name:", "  waba-id: \"100000000000999\"\n      name:"), "waba-id", "cuenta");
        assertRejected(MINIMAL.replace("  name:", "  demo: true\n      name:"), "demo", "base");
        assertRejected(MINIMAL.replace("  name:", "  demo: false\n      name:"), "demo", "base");
        assertRejected(MINIMAL.replace("  name:", "  meta-payer: negocio\n      name:"), "meta-payer", "paga");
    }

    /** El binder admite otras formas de escribir el campo; el rechazo no depende de cómo se escriba. */
    @Test
    void rechazaLoQueEsDeLaBaseEscritoDeOtraForma() {
        assertRejected(MINIMAL.replace("  name:", "  phoneNumberId: \"999\"\n      name:"), "phone-number-id", "número");
        assertRejected(MINIMAL.replace("  name:", "  OWNER_EMAIL: otro@example.com\n      name:"), "owner-email", "correo");
    }

    /**
     * El binder de Spring ignora los caracteres que no son letras ni números al casar el nombre: «re@minders» llega a
     * agenda.reminders. La guarda por nombre no lo ve; se rechaza mirando la ficha ya enlazada.
     */
    @Test
    void rechazaLoQueEsDeLaBaseEscritoConUnCaracterRaroEnLaClave() {
        assertRejected(MINIMAL.replace("  name:", "  phone@number@id: \"999\"\n      name:"), "phone-number-id", "número");
        assertRejected(MINIMAL.replace("  name:", "  phone number id: \"999\"\n      name:"), "phone-number-id", "número");
        assertRejected(MINIMAL.replace("  name:", "  owner@email: otro@example.com\n      name:"), "owner-email", "correo");
        assertRejected(MINIMAL.replace("  name:", "  wa@ba$id: \"100000000000999\"\n      name:"), "waba-id", "cuenta");
        assertRejected(MINIMAL.replace("  name:", "  de@mo: true\n      name:"), "demo", "base");
        assertRejected(MINIMAL.replace("  name:", "  meta@payer: negocio\n      name:"), "meta-payer", "paga");
    }

    @Test
    void rechazaLosRecordatoriosDeLaAgendaEscritosConUnCaracterRaroEnLaClave() throws IOException {
        for (String key : new String[] {"re@minders", "re minders", "re$minders", "Re@Minders", "re-min@ders"}) {
            String withReminders = lola().replace("        proposal-ttl: 15m\n",
                    "        proposal-ttl: 15m\n        " + key + ":\n          template: recordatorio_cita_v1\n");

            assertThat(withReminders).contains(key);
            assertRejected(withReminders, "agenda.reminders", "recordatorios");
        }
    }

    @Test
    void rechazaLosRecordatoriosDeLaAgenda() throws IOException {
        String withReminders = lola().replace("        proposal-ttl: 15m\n",
                "        proposal-ttl: 15m\n        reminders:\n          template: recordatorio_cita_v1\n");

        assertThat(withReminders).contains("reminders:");
        assertRejected(withReminders, "agenda.reminders", "recordatorios");
    }

    @Test
    void rechazaUnaAgendaQueNoEsDePruebas() throws IOException {
        assertRejected(lola().replace("type: test", "type: own"), "agenda", "type: test");
        assertRejected(lola().replace("type: test", "type: otra"), "agenda", "type: test");
    }

    @Test
    void rechazaUnPerfilSinLoObligatorioDiciendoQueCampo() {
        assertRejected(MINIMAL.replace("""
                      instructions: |
                        Eres el asistente de Peluquería Lola.
                """, ""), "instructions");
        assertRejected(MINIMAL.replace("      name: Peluquería Lola\n", ""), "name");
        assertRejected(MINIMAL.replace("      fallback-reply: \"No te puedo contestar ahora.\"\n", ""), "fallbackReply");
    }

    /** Las anotaciones de dentro de la agenda también se validan, como al arrancar. */
    @Test
    void validaLaAgendaConLasMismasAnotacionesQueUnaFicha() throws IOException {
        assertRejected(lola().replace("horizon-days: 14", "horizon-days: 0"), "horizonDays");
        assertRejected(lola().replace("price-eur: 25", "price-eur: -1"), "priceEur");
    }

    @Test
    void validaLoQueValidaLaFabricaDeLasFichas() throws IOException {
        // Un horario con una hora que no existe y closed-dates sin hours, como en una ficha.
        assertRejected(MINIMAL.replace("  name:", "  hours:\n        monday: [\"25:00-30:00\"]\n      name:"), "horario");
        assertRejected(MINIMAL.replace("  name:", "  closed-dates: [2026-12-25]\n      name:"), "closed-dates");
        assertRejected(lola().replace("        professional: p01\n", ""), "agenda");
        assertRejected(MINIMAL.replace("  name:", "  silence-after-business-reply: 30d\n      name:"), "silencio");
    }

    @Test
    void rechazaUnYamlRotoVacioOConVariosNegocios() {
        assertThatThrownBy(() -> parser.business(profile("assistant: [esto no, cierra")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("YAML");
        assertThatThrownBy(() -> parser.business(profile("# solo un comentario\n")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("vacío");
        assertThatThrownBy(() -> parser.business(profile("otra:\n  cosa: 1\n")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("un solo negocio").hasMessageContaining("0");
        assertThatThrownBy(() -> parser.business(profile(MINIMAL + MINIMAL.lines().skip(2).reduce("", (a, b) -> a + b + "\n"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("un solo negocio");
        assertThatThrownBy(() -> parser.business(profile("---\nassistant: {}\n---\nassistant: {}\n")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("varios documentos");
    }

    @Test
    void rechazaUnYamlDescomunal() {
        assertThatThrownBy(() -> parser.business(profile(MINIMAL + "# " + "x".repeat(DemoBusinessFromYaml.MAX_YAML_CHARS))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("demasiado grande");
    }

    /** Un perfil no lee el entorno: ${…} se queda como texto. */
    @Test
    void noResuelveMarcadoresDeEntorno() {
        Business business = parser.business(profile(MINIMAL.replace("Eres el asistente de Peluquería Lola.",
                "Eres el asistente. ${HOME} ${PATH} ${assistant.whatsapp.app-secret}")));

        assertThat(business.instructions()).contains("${HOME}").contains("${PATH}").contains("${assistant.whatsapp.app-secret}");
    }

    /** Los mensajes de error dicen qué hay que cambiar, pero nunca llevan el contenido de la ficha. */
    @Test
    void losMensajesDeErrorNoLlevanElContenidoDeLaFicha() {
        String yaml = MINIMAL.replace("  name:", "  silence-after-business-reply: SECRETO-DEL-NEGOCIO\n      name:");

        assertThatThrownBy(() -> parser.business(profile(yaml))).isInstanceOf(IllegalArgumentException.class)
                .satisfies(e -> {
                    assertThat(e.getMessage()).doesNotContain("SECRETO-DEL-NEGOCIO");
                    assertThat(e.getMessage()).contains("peluqueria-lola");
                });
        assertThatThrownBy(() -> parser.business(profile("assistant: [SECRETO-DEL-NEGOCIO, cierra")))
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("SECRETO-DEL-NEGOCIO"));
    }

    private void assertRejected(String yaml, String... expectedInMessage) {
        assertThatThrownBy(() -> parser.business(profile(yaml)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("peluqueria-lola")
                .satisfies(e -> {
                    for (String expected : expectedInMessage) {
                        assertThat(e.getMessage()).contains(expected);
                    }
                });
    }
}
