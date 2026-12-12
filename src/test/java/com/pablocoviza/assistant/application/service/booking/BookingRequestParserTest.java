package com.pablocoviza.assistant.application.service.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.application.service.booking.BookingRequest.DayPart;
import com.pablocoviza.assistant.application.service.booking.BookingRequest.Intent;
import com.pablocoviza.assistant.application.service.booking.BookingRequest.TimeMode;
import com.pablocoviza.assistant.domain.agenda.BookableService;
import com.pablocoviza.assistant.support.AgendaFixtures;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import com.pablocoviza.assistant.domain.agenda.Professional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.Yaml;

/**
 * El intérprete con los servicios de Barbería Centro y hoy jueves 22/10/2026 (el domingo 25 cambia la hora). Columnas:
 * frase, intención, servicio (o «?» si nombra dos), día, franja, hora y modo; «-» es que no lo entiende.
 */
class BookingRequestParserTest {

    private static final LocalDate THURSDAY = LocalDate.of(2026, 10, 22);
    private static final List<BookableService> CENTRO = AgendaFixtures.barberiaCentro().services();

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', nullValues = "-", textBlock = """
            ¿Tienes hueco mañana a las 5 para un corte?                | BOOK   | s01 | 2026-10-23 | -         | 17:00 | AT
            Quiero cita para un corte el jueves por la tarde           | BOOK   | s01 | 2026-10-29 | AFTERNOON | -     | -
            Quiero cita                                                | BOOK   | -   | -          | -         | -     | -
            CITA                                                       | BOOK   | -   | -          | -         | -     | -
            ¿Hace falta cita previa?                                   | BOOK   | -   | -          | -         | -     | -
            Hola, ¿tenéis hueco mañana por la tarde?                   | BOOK   | -   | 2026-10-23 | AFTERNOON | -     | -
            Hola, ¿tenéis hueco mañana a las 18:00 para corte y barba? | BOOK   | s02 | 2026-10-23 | -         | 18:00 | AT
            ¿Tenéis hueco mañana a las 18:00 para corte y barba?       | BOOK   | s02 | 2026-10-23 | -         | 18:00 | AT
            Buenas tardes, ¿tenéis hueco mañana a las 18:00 para corte y barba? | BOOK | s02 | 2026-10-23 | - | 18:00 | AT
            Buenos días, quiero cita mañana por la mañana              | BOOK   | -   | 2026-10-23 | MORNING   | -     | -
            Buenas noches, ¿hay hora el lunes a las 10 para barba?     | BOOK   | s04 | 2026-10-26 | -         | 10:00 | AT
            ¿Me cortas el sábado a las 11?                             | BOOK   | s01 | 2026-10-24 | -         | 11:00 | AT
            ¿Puedo ir mañana a las 10 para corte y barba?              | BOOK   | s02 | 2026-10-23 | -         | 10:00 | AT
            Corte de pelo y barba el viernes a las cinco y media       | BOOK   | s02 | 2026-10-23 | -         | 17:30 | AT
            Quiero pedir cita para mi hijo el martes                   | BOOK   | s03 | 2026-10-27 | -         | -     | -
            ¿Hay hora el lunes 26 por la mañana para barba?            | BOOK   | s04 | 2026-10-26 | MORNING   | -     | -
            Barba el lunes a las 5                                     | BOOK   | s04 | 2026-10-26 | -         | 17:00 | AT
            Cita el 23 de octubre a las 18:30 para mechas              | BOOK   | s05 | 2026-10-23 | -         | 18:30 | AT
            Reserva para color el 3/11 a las 12                        | BOOK   | s06 | 2026-11-03 | -         | 12:00 | AT
            Mañana por la mañana, ¿me podéis atender para un afeitado? | BOOK   | s04 | 2026-10-23 | MORNING   | -     | -
            ¿Tenéis algo libre pasado mañana a las 6 menos cuarto?     | BOOK   | -   | 2026-10-24 | -         | 17:45 | AT
            Quiero un corte a partir de las 6                          | BOOK   | s01 | -          | -         | 18:00 | FROM
            Turno para el niño antes de las 12                         | BOOK   | s03 | -          | -         | 12:00 | UNTIL
            Quiero cita esta tarde                                     | BOOK   | -   | 2026-10-22 | AFTERNOON | -     | -
            Cita hoy a última hora para barba                          | BOOK   | s04 | 2026-10-22 | LATE      | -     | -
            Quiero cita a la una y media                               | BOOK   | -   | -          | -         | 13:30 | AT
            ¿Tienes hueco a las 10 de la noche?                        | BOOK   | -   | -          | LATE      | 22:00 | AT
            ¿Tenéis cita a las 8 de la mañana?                         | BOOK   | -   | -          | MORNING   | 08:00 | AT
            Cita mañana a las 17h                                      | BOOK   | -   | 2026-10-23 | -         | 17:00 | AT
            Cita mañana 17:30                                          | BOOK   | -   | 2026-10-23 | -         | 17:30 | AT
            Cita mañana a las 5 de la tarde                            | BOOK   | -   | 2026-10-23 | AFTERNOON | 17:00 | AT
            Cita para el domingo                                       | BOOK   | -   | 2026-10-25 | -         | -     | -
            Cita el 25 a las 2 y media de la mañana                    | BOOK   | -   | 2026-10-25 | MORNING   | 02:30 | AT
            Cita para el 31                                            | BOOK   | -   | 2026-10-31 | -         | -     | -
            Quiero cita el próximo jueves                              | BOOK   | -   | 2026-10-29 | -         | -     | -
            Cita el viernes de la semana que viene                     | BOOK   | -   | 2026-10-30 | -         | -     | -
            Cita este jueves                                           | BOOK   | -   | 2026-10-22 | -         | -     | -
            Quiero cita el martes o el miércoles                       | BOOK   | -   | -          | -         | -     | -
            Hoy no puedo, ¿cita mañana?                                | BOOK   | -   | -          | -         | -     | -
            Cita mañana jueves                                         | BOOK   | -   | -          | -         | -     | -
            Cita mañana viernes                                        | BOOK   | -   | 2026-10-23 | -         | -     | -
            Cita el 2 de enero                                         | BOOK   | -   | 2027-01-02 | -         | -     | -
            Cita el 30 de febrero                                      | BOOK   | -   | -          | -         | -     | -
            Cita el 10                                                 | BOOK   | -   | 2026-11-10 | -         | -     | -
            Cita el 31/12/26                                           | BOOK   | -   | 2026-12-31 | -         | -     | -
            Corte y mechas el viernes                                  | BOOK   | ?   | 2026-10-23 | -         | -     | -
            ¿Me hacéis mechas el sábado por la mañana?                 | BOOK   | s05 | 2026-10-24 | MORNING   | -     | -
            Quiero teñirme el viernes por la tarde                     | BOOK   | s06 | 2026-10-23 | AFTERNOON | -     | -
            ¿Me cortáis sobre las 6?                                   | BOOK   | s01 | -          | -         | 18:00 | AT
            Barba hacia las 7 y cuarto                                 | BOOK   | s04 | -          | -         | 19:15 | AT
            Corte a eso de las 4                                       | BOOK   | s01 | -          | -         | 16:00 | AT
            Corte entre las 5 y las 7                                  | BOOK   | s01 | -          | -         | 17:00 | FROM
            Cita mañana por la tarde a las 10                          | BOOK   | -   | 2026-10-23 | AFTERNOON | 22:00 | AT
            Cita mañana a las 8                                        | BOOK   | -   | 2026-10-23 | -         | 20:00 | AT
            Cita mañana a las 9                                        | BOOK   | -   | 2026-10-23 | -         | 09:00 | AT
            Cita mañana a las 12                                       | BOOK   | -   | 2026-10-23 | -         | 12:00 | AT
            Cita mañana a la 1 del mediodía                            | BOOK   | -   | 2026-10-23 | -         | 13:00 | AT
            Cita mañana a las 6 menos 10                               | BOOK   | -   | 2026-10-23 | -         | 17:50 | AT
            Cita mañana a las 25                                       | BOOK   | -   | 2026-10-23 | -         | -     | -
            Necesito cambiar la hora de mi cita                        | CHANGE | -   | -          | -         | -     | -
            Cámbiala al viernes a las 6                                | CHANGE | -   | 2026-10-23 | -         | 18:00 | AT
            Cámbiala al martes a las 6                                 | CHANGE | -   | 2026-10-27 | -         | 18:00 | AT
            ¿Puedo mover el turno a otro día?                          | CHANGE | -   | -          | -         | -     | -
            Quiero adelantar mi cita a las 11                          | CHANGE | -   | -          | -         | 11:00 | AT
            Quiero cambiar                                             | CHANGE | -   | -          | -         | -     | -
            Retrásamela media hora                                     | CHANGE | -   | -          | -         | -     | -
            Quiero cancelar la cita del jueves                         | CANCEL | -   | 2026-10-29 | -         | -     | -
            No puedo ir, anula mi reserva                              | CANCEL | -   | -          | -         | -     | -
            Cancélala                                                  | CANCEL | -   | -          | -         | -     | -
            cancelar                                                   | CANCEL | -   | -          | -         | -     | -
            Anúlame la cita de mañana, por favor                       | CANCEL | -   | 2026-10-23 | -         | -     | -
            mis citas                                                  | MANAGE | -   | -          | -         | -     | -
            ¿A qué hora era mi cita?                                   | MANAGE | -   | -          | -         | -     | -
            No puedo llegar a mi cita de las 5                         | MANAGE | -   | -          | -         | -     | -
            Sí                                                         | YES    | -   | -          | -         | -     | -
            Ok!                                                        | YES    | -   | -          | -         | -     | -
            de acuerdo                                                 | YES    | -   | -          | -         | -     | -
            ¿Cuánto cuesta un corte?                                   | NONE   | -   | -          | -         | -     | -
            ¿A qué hora cerráis el sábado?                             | NONE   | -   | -          | -         | -     | -
            ¿Abrís el sábado?                                          | NONE   | -   | -          | -         | -     | -
            Quiero cambiar de corte de pelo                            | NONE   | -   | -          | -         | -     | -
            Sí, pero ¿cuánto cuesta la barba?                          | NONE   | -   | -          | -         | -     | -
            Hola                                                       | NONE   | -   | -          | -         | -     | -
            ¿El corte cuesta 15,50 o 17.30?                            | NONE   | -   | -          | -         | -     | -
            ¿Cuánto cuesta el tinte? ¿15 €?                            | NONE   | -   | -          | -         | -     | -
            ¡Hasta mañana!                                             | NONE   | -   | -          | -         | -     | -
            ¿Tenéis cambio de 50?                                      | NONE   | -   | -          | -         | -     | -
            Adelante, gracias                                          | NONE   | -   | -          | -         | -     | -
            Llego tarde, voy con retraso                               | NONE   | -   | -          | -         | -     | -
            """)
    void entiendeLaFrase(String text, Intent intent, String service, LocalDate date, DayPart part, LocalTime time,
            TimeMode mode) {
        BookingRequest request = BookingRequestParser.parse(text, CENTRO, THURSDAY);

        assertThat(request.intent()).as("intención").isEqualTo(intent);
        assertThat(request.service()).as("servicio").isEqualTo("?".equals(service) ? null : service);
        assertThat(request.serviceAmbiguous()).as("servicio ambiguo").isEqualTo("?".equals(service));
        assertThat(request.when().date()).as("día").isEqualTo(date);
        assertThat(request.when().part()).as("franja").isEqualTo(part);
        assertThat(request.when().time()).as("hora").isEqualTo(time);
        assertThat(request.when().mode()).as("modo").isEqualTo(mode);
    }

    /** El día cuenta desde el que se da como hoy: fin de mes, fin de año y «el mismo día de la semana». */
    @ParameterizedTest(name = "{1} dicho el {0}")
    @CsvSource(delimiter = '|', nullValues = "-", textBlock = """
            2026-11-10 | Cita el 31                    | -
            2026-11-30 | Cita el 31                    | -
            2026-11-30 | Cita el 1                     | 2026-12-01
            2026-12-28 | Cita el 2 de enero            | 2027-01-02
            2026-12-28 | Cita el lunes                 | 2027-01-04
            2026-10-26 | Cita el lunes                 | 2026-11-02
            2026-10-26 | Cita este lunes               | 2026-10-26
            2026-10-26 | Cita el lunes que viene       | 2026-11-02
            2026-10-26 | Cita mañana                   | 2026-10-27
            2026-10-31 | Cita mañana                   | 2026-11-01
            2026-10-31 | Cita el 5/11/2025             | -
            """)
    void elDiaCuentaDesdeHoy(LocalDate today, String text, LocalDate expected) {
        assertThat(BookingRequestParser.parse(text, CENTRO, today).when().date()).isEqualTo(expected);
    }

    @Test
    void ganaLaFormaMasLargaYDosServiciosNoSonNinguno() {
        assertThat(parse("cita corte y barba").service()).isEqualTo("s02");
        assertThat(parse("cita corte de niño").service()).isEqualTo("s03");
        assertThat(parse("cita para un CORTE caballero").service()).isEqualTo("s01");
        assertThat(parse("cita para afeitarme y cortarme").serviceAmbiguous()).isTrue();
        assertThat(parse("cita para cortarle el pelo a mi hijo").serviceAmbiguous()).isTrue();
        // Sin alias, el nombre del servicio.
        assertThat(BookingRequestParser.parse("cita para un corte", List.of(new BookableService("s01", "Corte",
                Duration.ofMinutes(30), BigDecimal.TEN)), THURSDAY).service()).isEqualTo("s01");
        // Palabras que contienen un alias no son el alias.
        assertThat(parse("cita para recortes").service()).isNull();
    }

    @Test
    void unaPalabraNoPuedeNombrarDosServicios() {
        List<BookableService> services = List.of(
                new BookableService("s01", "Corte", Duration.ofMinutes(30), BigDecimal.TEN, List.of("pelo")),
                new BookableService("s02", "Lavado", Duration.ofMinutes(15), BigDecimal.ONE, List.of("Pelo")));

        assertThatThrownBy(() -> AgendaFixtures.withServices(services))
                .hasMessageContaining("«pelo» nombra a la vez los servicios s01 y s02");
        assertThatThrownBy(() -> new BookableService("s01", "Corte", Duration.ofMinutes(30), BigDecimal.TEN, List.of("¿?")))
                .hasMessageContaining("Alias no válido");
        assertThat(new BookableService("s01", "Corte", Duration.ofMinutes(30), BigDecimal.TEN, List.of("Teñir", "teñir"))
                .aliases()).containsExactly("tenir");
    }

    /**
     * Los ejemplos que la IA da al cliente (las frases entre comillas del prompt de cada ficha) son frases que el
     * código entiende con los servicios de esa ficha: si alguien cambia un prompt, este test le obliga a comprobar
     * el ejemplo nuevo.
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"config/demo-barberia-norte.yml"})
    void losEjemplosDelPromptSeEntienden(String ficha) throws IOException {
        Map<String, Object> business = firstBusiness(Path.of(ficha));
        List<BookableService> services = services(business);
        Map<String, Intent> examples = new LinkedHashMap<>();
        Matcher quoted = Pattern.compile("«([^»]+)»").matcher((String) business.get("instructions"));
        while (quoted.find()) {
            examples.put(quoted.group(1), BookingRequestParser.parse(quoted.group(1), services, THURSDAY).intent());
        }

        assertThat(examples).isEqualTo(Map.of("sí", Intent.YES, "barba el lunes a las 5", Intent.BOOK,
                "cámbiala al martes a las 6", Intent.CHANGE, "cancélala", Intent.CANCEL, "cita", Intent.BOOK));
        BookingRequest booking = BookingRequestParser.parse("barba el lunes a las 5", services, THURSDAY);
        assertThat(services.stream().filter(s -> s.id().equals(booking.service())).map(BookableService::name))
                .containsExactly("Barba");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> firstBusiness(Path ficha) throws IOException {
        Map<String, Object> root = new Yaml().load(Files.readString(ficha));
        Map<String, Object> assistant = (Map<String, Object>) root.get("assistant");
        return ((List<Map<String, Object>>) assistant.get("businesses")).getFirst();
    }

    /** Solo cuentan el id, el nombre y los alias: la duración y el precio no cambian lo que se entiende. */
    @SuppressWarnings("unchecked")
    private static List<BookableService> services(Map<String, Object> business) {
        Map<String, Object> agenda = (Map<String, Object>) business.get("agenda");
        return ((List<Map<String, Object>>) agenda.get("services")).stream()
                .map(s -> new BookableService((String) s.get("id"), (String) s.get("name"), Duration.ofMinutes(30),
                        BigDecimal.ONE, (List<String>) s.get("aliases")))
                .toList();
    }

    /** «Con Marc» solo cuenta si el negocio tiene más de un profesional y alguno se llama así. */
    @Test
    void conMarcPideAEseProfesional() {
        List<Professional> two = List.of(new Professional("p01", "Marc"), new Professional("p02", "Laura"));

        assertThat(BookingRequestParser.parse("corte el jueves a las 5 con marc", CENTRO, two, THURSDAY).professional()).isEqualTo("p01");
        assertThat(BookingRequestParser.parse("Cita con Laura", CENTRO, two, THURSDAY).professional()).isEqualTo("p02");
        assertThat(BookingRequestParser.parse("cita con Pepe", CENTRO, two, THURSDAY).professional()).isNull();
        assertThat(BookingRequestParser.parse("cita con marc", CENTRO, List.of(new Professional("p01", "Marc")), THURSDAY)
                .professional()).as("con uno solo no se busca").isNull();
        assertThat(parse("cita con marc").professional()).isNull();
    }

    private static BookingRequest parse(String text) {
        return BookingRequestParser.parse(text, CENTRO, THURSDAY);
    }

    /** BAJA, la palabra del pie de la plantilla del recordatorio: darse de baja de los recordatorios. */
    @Test
    void bajaEsDarseDeBajaDeLosRecordatorios() {
        assertThat(parse("BAJA").intent()).isEqualTo(Intent.OPT_OUT);
        assertThat(parse("Baja").intent()).isEqualTo(Intent.OPT_OUT);
        assertThat(parse("quiero darme de baja de la cita").intent()).isNotEqualTo(Intent.OPT_OUT);
    }
}
