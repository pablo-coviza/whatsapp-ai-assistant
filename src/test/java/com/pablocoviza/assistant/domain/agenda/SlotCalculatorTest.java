package com.pablocoviza.assistant.domain.agenda;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.support.AgendaFixtures;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SlotCalculatorTest {

    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    private static final AgendaSettings CENTRO = AgendaFixtures.barberiaCentro();
    private final SlotCalculator calculator = new SlotCalculator(CENTRO, MADRID);

    /** Lunes 26/10/2026 a las 9:00 de Madrid (CET, ya pasado el cambio de hora). */
    private static final Instant MONDAY_9 = Instant.parse("2026-10-26T08:00:00Z");
    private static final LocalDate TUESDAY = LocalDate.of(2026, 10, 27);

    @Test
    void unMartesDeJdDaLosHuecosDeMananaYTardeSinCruzarLaPausa() {
        List<LocalTime> starts = starts(calculator.freeSlots(TUESDAY, service("s02"), List.of(), null, MONDAY_9));

        // Corte y barba, 40 min, cada 15 min: el último de la mañana a las 13:15 (acaba a las 13:55).
        assertThat(starts).startsWith(LocalTime.of(10, 0), LocalTime.of(10, 15)).contains(LocalTime.of(13, 15), LocalTime.of(15, 30))
                .doesNotContain(LocalTime.of(13, 30), LocalTime.of(14, 0), LocalTime.of(15, 15), LocalTime.of(19, 30))
                .endsWith(LocalTime.of(19, 15))
                .hasSize(14 + 16);
    }

    @Test
    void elSabadoAbreALasDosYMediaYElDomingoNada() {
        LocalDate saturday = LocalDate.of(2026, 10, 31);
        LocalDate sunday = LocalDate.of(2026, 11, 1);

        assertThat(starts(calculator.freeSlots(saturday, service("s01"), List.of(), null, MONDAY_9)))
                .contains(LocalTime.of(13, 30), LocalTime.of(14, 30))
                .doesNotContain(LocalTime.of(14, 0), LocalTime.of(14, 15))
                .endsWith(LocalTime.of(19, 30));
        assertThat(calculator.freeSlots(sunday, service("s01"), List.of(), null, MONDAY_9)).isEmpty();
    }

    @Test
    void unDiaCerradoNoTieneHuecos() {
        SlotCalculator closed = new SlotCalculator(AgendaFixtures.barberiaCentro(Set.of(TUESDAY), 2, 3), MADRID);

        assertThat(closed.freeSlots(TUESDAY, service("s01"), List.of(), null, MONDAY_9)).isEmpty();
        assertThat(closed.freeSlots(TUESDAY.plusDays(1), service("s01"), List.of(), null, MONDAY_9)).isNotEmpty();
    }

    @Test
    void respetaLaAntelacionMinimaYNoOfreceNadaPasado() {
        // Martes a las 10:20: con 1 h de antelación, lo primero es a las 11:30 (las 11:15 quedan antes de las 11:20).
        Instant now = ZonedDateTime.of(TUESDAY, LocalTime.of(10, 20), MADRID).toInstant();

        assertThat(starts(calculator.freeSlots(TUESDAY, service("s01"), List.of(), null, now)))
                .startsWith(LocalTime.of(11, 30));
        assertThat(calculator.freeSlots(TUESDAY.minusDays(1), service("s01"), List.of(), null, now)).isEmpty();
    }

    @Test
    void elHorizonteSonCatorceDiasContandoHoy() {
        assertThat(calculator.lastDay(MONDAY_9)).isEqualTo(LocalDate.of(2026, 11, 8));
        assertThat(calculator.freeSlots(LocalDate.of(2026, 11, 7), service("s01"), List.of(), null, MONDAY_9)).isNotEmpty();
        assertThat(calculator.freeSlots(LocalDate.of(2026, 11, 9), service("s01"), List.of(), null, MONDAY_9)).isEmpty();
    }

    @Test
    void loOcupadoNoSeOfreceYUnaCitaPuedeEmpezarCuandoAcabaOtra() {
        Interval taken = new Interval(at(TUESDAY, 10, 30), at(TUESDAY, 11, 0));

        List<LocalTime> starts = starts(calculator.freeSlots(TUESDAY, service("s01"),
                List.of(new BusyInterval("otra", taken)), null, MONDAY_9));

        assertThat(starts).contains(LocalTime.of(10, 0), LocalTime.of(11, 0))
                .doesNotContain(LocalTime.of(10, 15), LocalTime.of(10, 30), LocalTime.of(10, 45));
    }

    @Test
    void alCambiarUnaCitaNoCuentaLaPropia() {
        Interval own = new Interval(at(TUESDAY, 10, 30), at(TUESDAY, 11, 0));

        assertThat(starts(calculator.freeSlots(TUESDAY, service("s01"), List.of(new BusyInterval("mia", own)), "mia", MONDAY_9)))
                .contains(LocalTime.of(10, 15), LocalTime.of(10, 30), LocalTime.of(10, 45));
    }

    @Test
    void conElHorarioDeJdElCambioDeHoraNoLeAfecta() {
        Instant friday = Instant.parse("2026-10-23T08:00:00Z");
        // Sábado 24 (CEST, UTC+2) y lunes 26 (CET, UTC+1): las 10:00 de Madrid son 08:00 y 09:00 UTC.
        assertThat(calculator.freeSlots(LocalDate.of(2026, 10, 24), service("s01"), List.of(), null, friday).getFirst().start())
                .isEqualTo(Instant.parse("2026-10-24T08:00:00Z"));
        assertThat(calculator.freeSlots(LocalDate.of(2026, 10, 26), service("s01"), List.of(), null, friday).getFirst().start())
                .isEqualTo(Instant.parse("2026-10-26T09:00:00Z"));
    }

    /** Un negocio inventado que abre de madrugada el domingo: nada empieza ni acaba en la hora repetida u omitida. */
    @Test
    void noOfreceHuecosEnLaHoraRepetidaNiEnLaOmitida() {
        AgendaSettings night = settings(Map.of(DayOfWeek.SUNDAY, List.of(TimeRange.parse("00:00-04:00"))), Duration.ofMinutes(30),
                Duration.ZERO, Duration.ZERO, 14);
        SlotCalculator nightCalculator = new SlotCalculator(night, MADRID);
        BookableService half = new BookableService("s01", "Corte", Duration.ofMinutes(30), BigDecimal.TEN);
        List<LocalTime> expected = List.of(LocalTime.of(0, 0), LocalTime.of(0, 30), LocalTime.of(1, 0), LocalTime.of(3, 0),
                LocalTime.of(3, 30));

        // 25/10/2026: de 2:00 a 3:00 existe dos veces. 28/03/2027: de 2:00 a 3:00 no existe.
        LocalDate autumn = LocalDate.of(2026, 10, 25);
        LocalDate spring = LocalDate.of(2027, 3, 28);
        List<Interval> autumnSlots = nightCalculator.freeSlots(autumn, half, List.of(), null, noonBefore(autumn));
        List<Interval> springSlots = nightCalculator.freeSlots(spring, half, List.of(), null, noonBefore(spring));

        assertThat(starts(autumnSlots, nightCalculator)).isEqualTo(expected);
        assertThat(starts(springSlots, nightCalculator)).isEqualTo(expected);
        // Las 3:00 del 25/10 ya son CET: 02:00 UTC.
        assertThat(autumnSlots.get(3).start()).isEqualTo(Instant.parse("2026-10-25T02:00:00Z"));
        assertThat(springSlots.get(3).start()).isEqualTo(Instant.parse("2027-03-28T01:00:00Z"));
        assertThat(autumnSlots).allSatisfy(slot -> assertThat(Duration.between(slot.start(), slot.end())).isEqualTo(Duration.ofMinutes(30)));
    }

    /**
     * Test por propiedades (plan, 5.2): 2.000 agendas, ocupaciones y relojes al azar con semilla fija, contra una
     * comprobación de fuerza bruta minuto a minuto. Ningún hueco de más y ninguno de menos.
     */
    @Test
    void coincideConLaFuerzaBrutaEnDosMilEscenarios() {
        Random random = new Random(20261021L);
        int slotsSeen = 0;
        for (int scenario = 0; scenario < 2000; scenario++) {
            Map<DayOfWeek, List<TimeRange>> hours = new EnumMap<>(DayOfWeek.class);
            for (DayOfWeek day : DayOfWeek.values()) {
                List<TimeRange> ranges = new ArrayList<>();
                int cursor = random.nextInt(12) * 60;
                for (int r = random.nextInt(3); r > 0 && cursor < 23 * 60; r--) {
                    int start = cursor + random.nextInt(24) * 5;
                    int end = Math.min(start + 15 + random.nextInt(60) * 5, 23 * 60 + 55);
                    if (end > start) {
                        ranges.add(new TimeRange(LocalTime.ofSecondOfDay(start * 60L), LocalTime.ofSecondOfDay(end * 60L)));
                    }
                    cursor = end + random.nextInt(12) * 5;
                }
                if (!ranges.isEmpty()) {
                    hours.put(day, ranges);
                }
            }
            if (hours.isEmpty()) {
                hours.put(DayOfWeek.MONDAY, List.of(TimeRange.parse("10:00-14:00")));
            }
            int horizon = 1 + random.nextInt(14);
            Duration step = Duration.ofMinutes(List.of(5, 10, 15, 30).get(random.nextInt(4)));
            Duration buffer = Duration.ofMinutes(5L * random.nextInt(3));
            Duration minNotice = Duration.ofMinutes(15 + 5L * random.nextInt(36));
            // Relojes de 2026 y 2027, con las semanas de los cambios de hora más a menudo.
            Instant now = random.nextInt(3) == 0
                    ? Instant.parse(random.nextBoolean() ? "2026-10-22T00:00:00Z" : "2027-03-25T00:00:00Z")
                            .plusSeconds(random.nextInt(5 * 24 * 60) * 60L)
                    : Instant.parse("2026-01-01T00:00:00Z").plusSeconds(random.nextInt(700 * 24 * 60) * 60L);
            LocalDate today = LocalDate.ofInstant(now, MADRID);
            Set<LocalDate> closed = new HashSet<>();
            for (int i = random.nextInt(3); i > 0; i--) {
                closed.add(today.plusDays(random.nextInt(horizon + 1)));
            }
            AgendaSettings settings = new AgendaSettings("Calle Falsa, 1", "p01",
                    List.of(new BookableService("s01", "Servicio", Duration.ofMinutes(5 + 5L * random.nextInt(24)), BigDecimal.ONE)),
                    hours, closed, step, buffer, minNotice, horizon, 2, 3, Duration.ofMinutes(15));
            BookableService service = settings.services().getFirst();
            List<BusyInterval> busy = new ArrayList<>();
            for (int i = random.nextInt(9); i > 0; i--) {
                Instant start = now.plusSeconds(random.nextInt(horizon * 24 * 12) * 300L);
                busy.add(new BusyInterval("c" + i, new Interval(start, start.plusSeconds((1 + random.nextInt(24)) * 300L))));
            }
            SlotCalculator scenarioCalculator = new SlotCalculator(settings, MADRID);
            for (int d = -1; d <= horizon; d++) {
                LocalDate date = today.plusDays(d);
                List<Interval> actual = scenarioCalculator.freeSlots(date, service, busy, null, now);
                assertThat(actual).as("escenario %d, %s", scenario, date)
                        .isEqualTo(bruteForce(settings, service, busy, now, date));
                slotsSeen += actual.size();
            }
        }
        assertThat(slotsSeen).as("los escenarios dan huecos de verdad").isGreaterThan(50_000);
    }

    /** Minuto a minuto, sin la rejilla del cálculo: cada condición de la sección 6 del diseño, por separado. */
    private static List<Interval> bruteForce(AgendaSettings settings, BookableService service, List<BusyInterval> busy,
            Instant now, LocalDate date) {
        List<Interval> result = new ArrayList<>();
        LocalDate today = LocalDate.ofInstant(now, MADRID);
        if (date.isBefore(today) || !date.isBefore(today.plusDays(settings.horizonDays())) || settings.closedDates().contains(date)) {
            return result;
        }
        long length = service.duration().plus(settings.buffer()).toMinutes();
        for (int minute = 0; minute < 24 * 60; minute++) {
            LocalTime time = LocalTime.ofSecondOfDay(minute * 60L);
            boolean onGrid = false;
            for (TimeRange range : settings.hoursOn(date.getDayOfWeek())) {
                long fromStart = minute - range.start().toSecondOfDay() / 60;
                long end = minute + length;
                if (fromStart >= 0 && fromStart % settings.step().toMinutes() == 0 && end <= range.end().toSecondOfDay() / 60) {
                    onGrid = true;
                }
            }
            if (!onGrid) {
                continue;
            }
            LocalDateTime localStart = date.atTime(time);
            LocalDateTime localEnd = localStart.plusMinutes(length);
            if (MADRID.getRules().getValidOffsets(localStart).size() != 1 || MADRID.getRules().getValidOffsets(localEnd).size() != 1) {
                continue;
            }
            Instant start = localStart.atZone(MADRID).toInstant();
            Instant end = localEnd.atZone(MADRID).toInstant();
            if (Duration.between(start, end).toMinutes() != length || start.isBefore(now.plus(settings.minNotice()))) {
                continue;
            }
            boolean clash = busy.stream().anyMatch(b -> start.isBefore(b.interval().end()) && b.interval().start().isBefore(end));
            if (!clash) {
                result.add(new Interval(start, end));
            }
        }
        return result;
    }

    private static AgendaSettings settings(Map<DayOfWeek, List<TimeRange>> hours, Duration step, Duration buffer,
            Duration minNotice, int horizon) {
        return new AgendaSettings("Calle Falsa, 1", "p01",
                List.of(new BookableService("s01", "Corte", Duration.ofMinutes(30), BigDecimal.TEN)),
                hours, Set.of(), step, buffer, minNotice.isZero() ? Duration.ofMinutes(15) : minNotice, horizon, 2, 3,
                Duration.ofMinutes(15));
    }

    private BookableService service(String id) {
        return CENTRO.service(id).orElseThrow();
    }

    private List<LocalTime> starts(List<Interval> slots) {
        return starts(slots, calculator);
    }

    private static List<LocalTime> starts(List<Interval> slots, SlotCalculator calculator) {
        return slots.stream().map(slot -> calculator.localTime(slot.start())).toList();
    }

    private static Instant noonBefore(LocalDate date) {
        return at(date.minusDays(1), 12, 0);
    }

    private static Instant at(LocalDate date, int hour, int minute) {
        return ZonedDateTime.of(date, LocalTime.of(hour, minute), MADRID).toInstant();
    }
}
