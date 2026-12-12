package com.pablocoviza.assistant.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.service.booking.CalendarText;
import com.pablocoviza.assistant.domain.agenda.BookableService;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.DemoProfile;
import com.pablocoviza.assistant.domain.model.MetaPayer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;

/**
 * Los perfiles de demo que hay en el repo (en esta copia pública, los inventados de src/test/resources/demos) y la plantilla (config/demo-perfil.example.yml) se
 * construyen como negocio virtual con la misma validación que usa la app al leerlos de Firestore: así un perfil que no
 * valida se ve en el CI de la rama que lo añade, no cuando el negocio toca el enlace. Sin perfiles, el test pasa.
 */
class DemosConfigTest {

    private static final Path DEMOS = Path.of("src/test/resources/demos");
    private static final Path EXAMPLE = Path.of("config/demo-perfil.example.yml");
    /** La plantilla de la demo de una autoescuela (docs/plantilla-autoescuela.md). */
    private static final Path DRIVING_SCHOOL_TEMPLATE = Path.of("config/demo-autoescuela.example.yml");
    /** Un hueco de la plantilla: «[[lo que hay que poner]]». El del nombre se repite en varias normas. */
    private static final Pattern GAP = Pattern.compile("\\[\\[.*?]]");
    private static final String NAME_GAP = "[[NOMBRE]]";
    /** Las líneas de la plantilla que se borran si la autoescuela no tiene nada que poner en ellas. */
    private static final Set<String> OPTIONAL_BLOCKS = Set.of("Pasa también a la autoescuela:", "Cursos:");
    private static final Business BASE = new Business(new BusinessId("barberia-norte"), "Barbería Norte", "1234567892",
            "Eres el asistente de Barbería Norte.", "Fallback de la base", "owner@example.com", null, null, "ES",
            MetaPayer.PABLO, null, "100000000000999");
    /** Los países con tarifa en application.yml (assistant.pricing.meta-rates). */
    private static final Set<String> COUNTRIES_WITH_RATES = Set.of("ES", "MX", "CO", "AR", "CL", "PE");

    private final DemoBusinessFromYaml parser = new DemoBusinessFromYaml(BASE, Duration.ofHours(12), "prd",
            COUNTRIES_WITH_RATES::contains);

    @Test
    void cadaPerfilDeConfigDemosEsUnNegocioVirtualValido() throws IOException {
        for (Path file : profiles()) {
            String id = file.getFileName().toString().replaceFirst("\\.yml$", "");

            assertThat(DemoProfile.isValidId(id)).as("el nombre del fichero " + file + " es un id de perfil").isTrue();
            assertBusiness(file, id);
        }
    }

    @Test
    void laPlantillaDelPerfilEsUnNegocioVirtualValido() throws IOException {
        if (!Files.exists(EXAMPLE)) {
            return;
        }
        String yaml = Files.readString(EXAMPLE, StandardCharsets.UTF_8);
        String id = Fichas.businesses(new ByteArrayResource(yaml.getBytes(StandardCharsets.UTF_8))).getFirst().id();

        assertThat(DemoProfile.isValidId(id)).as("el id de la plantilla").isTrue();
        assertBusiness(EXAMPLE, id);
    }

    @Test
    void laPlantillaDeAutoescuelaEsUnNegocioVirtualValidoSinAgendaYConSuHorario() throws IOException {
        AssistantProperties.BusinessConfig template = configOf(Files.readString(DRIVING_SCHOOL_TEMPLATE, StandardCharsets.UTF_8));

        assertThat(DemoProfile.isValidId(template.id())).as("el id de la plantilla").isTrue();
        assertBusiness(DRIVING_SCHOOL_TEMPLATE, template.id());
        assertThat(template.agenda()).as("una autoescuela no reserva citas").isNull();
        assertThat(template.hours()).as("el horario de atención").isNotEmpty();
        assertThat(template.name()).as("el nombre es un hueco, el mismo de las normas").isEqualTo(NAME_GAP);
        assertThat(template.instructions()).contains(NAME_GAP);
    }

    /** Un hueco sin rellenar le llegaría al cliente tal cual, o a la IA como si fuera un dato. */
    @Test
    void ningunPerfilDeConfigDemosLlevaHuecosDeLaPlantillaSinRellenar() throws IOException {
        for (Path file : profiles()) {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                assertThat(lines.get(i)).as(file + ", línea " + (i + 1) + ": un hueco de la plantilla sin rellenar")
                        .doesNotContain("[[");
            }
        }
    }

    /** La plantilla se puede cumplir: rellena, no le falta nada de sí misma. */
    @Test
    void laPlantillaDeAutoescuelaRellenaCumpleLaPlantilla() throws IOException {
        AssistantProperties.BusinessConfig template = configOf(Files.readString(DRIVING_SCHOOL_TEMPLATE, StandardCharsets.UTF_8));
        String filled = GAP.matcher(template.instructions().replace(NAME_GAP, "Autoescuela Prueba")).replaceAll("un dato");

        assertThat(requirements(template, "Autoescuela Prueba")).as("lo que la plantilla exige").hasSizeGreaterThan(20);
        assertThat(missing(requirements(template, "Autoescuela Prueba"), filled)).isEmpty();
        assertThat(missing(requirements(template, "Autoescuela Prueba"), "Eres el asistente de otra cosa.\n")).hasSizeGreaterThan(20);
    }

    /** Qué exige la plantilla y cómo: una línea igual, una línea que empiece así (un bloque) o un texto dentro. */
    private record Requirement(String text, Kind kind) {
        enum Kind { LINE, START, INSIDE }
    }

    /**
     * Lo que no es hueco en las normas de la plantilla, con el nombre del negocio en su hueco: una línea sin huecos se
     * exige entera; de una con huecos, lo de antes del primero es el nombre del bloque (una línea empieza así) y lo de
     * después de cada uno, un texto que tiene que estar. Los bloques opcionales no se exigen.
     */
    private static List<Requirement> requirements(AssistantProperties.BusinessConfig template, String name) {
        List<Requirement> requirements = new ArrayList<>();
        for (String line : template.instructions().lines().filter(line -> !line.isBlank()).toList()) {
            String[] parts = GAP.split(line.replace(NAME_GAP, name), -1);
            if (parts.length == 1) {
                requirements.add(new Requirement(parts[0], Requirement.Kind.LINE));
                continue;
            }
            String start = parts[0].strip();
            if (OPTIONAL_BLOCKS.contains(start)) {
                continue;
            }
            if (start.chars().anyMatch(Character::isLetter)) {
                requirements.add(new Requirement(start, Requirement.Kind.START));
            }
            for (int i = 1; i < parts.length; i++) {
                String text = parts[i].replaceFirst("^[\\s.,;:]+", "").strip();
                if (text.chars().anyMatch(Character::isLetter)) {
                    requirements.add(new Requirement(text, Requirement.Kind.INSIDE));
                }
            }
        }
        return requirements;
    }

    /** Lo que a unas normas les falta de la plantilla. Con varias sedes, «Sedes:» vale por «Dirección:». */
    private static List<String> missing(List<Requirement> requirements, String instructions) {
        List<String> lines = instructions.lines().toList();
        return requirements.stream().filter(requirement -> !switch (requirement.kind()) {
            case LINE -> lines.contains(requirement.text());
            case START -> lines.stream().anyMatch(line -> line.startsWith(requirement.text())
                    || requirement.text().equals("Dirección:") && line.startsWith("Sedes:"));
            case INSIDE -> instructions.contains(requirement.text());
        }).map(Requirement::text).toList();
    }

    private void assertBusiness(Path file, String id) throws IOException {
        String yaml = Files.readString(file, StandardCharsets.UTF_8);

        Business business = parser.business(new DemoProfile(id, 1, yaml, Instant.now()));

        assertThat(business.id().value()).as(file.toString()).isEqualTo("demo-" + id);
        assertThat(business.phoneNumberId()).isEqualTo(BASE.phoneNumberId());
        assertThat(business.wabaId()).isEqualTo(BASE.wabaId());
        assertThat(business.ownerEmail()).isNull();
        assertThat(business.metaPayer()).isEqualTo(MetaPayer.PABLO);
        business.agendaSettings().ifPresent(agenda ->
                assertThat(agenda.reminders()).as("una demo no manda recordatorios").isNull());
    }

    /**
     * Lo que dice la IA y lo que enseñan los menús salen de dos sitios de la ficha: deben cuadrar (I1), como en cualquier
     * ficha con agenda. Aquí se comparan los valores (servicio, minutos y precio), no el formato: la plantilla escribe
     * «75 min» donde el menú dice «1 h 15 min», y es la misma duración.
     */
    @Test
    void elPromptDeCadaPerfilConAgendaDiceLosMismosServiciosYPreciosQueLosMenus() throws IOException {
        List<Path> files = new ArrayList<>(profiles());
        if (Files.exists(EXAMPLE)) {
            files.add(EXAMPLE);
        }
        for (Path file : files) {
            String yaml = Files.readString(file, StandardCharsets.UTF_8);
            AssistantProperties.BusinessConfig config = configOf(yaml);
            Business business = parser.business(new DemoProfile(config.id(), 1, yaml, Instant.now()));

            business.agendaSettings().ifPresent(agenda -> {
                for (BookableService service : agenda.services()) {
                    String price = CalendarText.price(service.priceEur());
                    String inMenu = "- " + service.name() + ": " + CalendarText.duration(service.duration()) + ", " + price + "\n";
                    String inMinutes = "- " + service.name() + ": " + service.duration().toMinutes() + " min, " + price + "\n";
                    assertThat(config.instructions()).as(file + ": " + service.name()).containsAnyOf(inMenu, inMinutes);
                }
                assertThat(config.instructions().lines().filter(line -> line.startsWith("- "))).as(file.toString())
                        .hasSize(agenda.services().size());
                assertThat(config.instructions()).as(file.toString()).contains(agenda.address())
                        .contains("no le preguntes si quiere reservar");
            });
        }
    }

    private static AssistantProperties.BusinessConfig configOf(String yaml) {
        try {
            return Fichas.businesses(new ByteArrayResource(yaml.getBytes(StandardCharsets.UTF_8))).getFirst();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<Path> profiles() throws IOException {
        if (!Files.isDirectory(DEMOS)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(DEMOS)) {
            return files.filter(file -> file.getFileName().toString().endsWith(".yml")).sorted().toList();
        }
    }
}
