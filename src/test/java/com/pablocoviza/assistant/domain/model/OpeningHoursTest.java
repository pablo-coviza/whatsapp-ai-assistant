package com.pablocoviza.assistant.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.domain.agenda.TimeRange;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class OpeningHoursTest {

    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    private static final Duration MARGIN = Duration.ofMinutes(30);
    /** Lunes a viernes de 10 a 14 y de 16 a 20; sábados de 9 a 14; domingo cerrado. Jueves 29/10 cerrado. */
    private static final OpeningHours HOURS = new OpeningHours(Map.of(
            DayOfWeek.MONDAY, List.of(TimeRange.parse("16:00-20:00"), TimeRange.parse("10:00-14:00")),
            DayOfWeek.TUESDAY, List.of(TimeRange.parse("10:00-14:00"), TimeRange.parse("16:00-20:00")),
            DayOfWeek.WEDNESDAY, List.of(TimeRange.parse("10:00-14:00"), TimeRange.parse("16:00-20:00")),
            DayOfWeek.THURSDAY, List.of(TimeRange.parse("10:00-14:00"), TimeRange.parse("16:00-20:00")),
            DayOfWeek.FRIDAY, List.of(TimeRange.parse("10:00-14:00"), TimeRange.parse("16:00-20:00")),
            DayOfWeek.SATURDAY, List.of(TimeRange.parse("09:00-14:00"))),
            Set.of(LocalDate.of(2026, 10, 29)));

    @Test
    void abiertoAhoraPrometeAntesDelCierreDeEseTramo() {
        Optional<OpeningHours.Opening> opening = HOURS.next(at("2026-10-26T11:00"), MARGIN);

        assertThat(opening).contains(new OpeningHours.Opening(LocalDate.of(2026, 10, 26), LocalTime.of(10, 0),
                LocalTime.of(14, 0), true));
    }

    @Test
    void conMenosDeMediaHoraParaCerrarPasaAlSiguienteTramo() {
        assertThat(HOURS.next(at("2026-10-26T13:31"), MARGIN)).contains(
                new OpeningHours.Opening(LocalDate.of(2026, 10, 26), LocalTime.of(16, 0), LocalTime.of(20, 0), false));
        assertThat(HOURS.next(at("2026-10-26T13:29"), MARGIN)).get().extracting(OpeningHours.Opening::open).isEqualTo(true);
    }

    @Test
    void antesDeAbrirPrometeElPrimerTramoDeHoy() {
        assertThat(HOURS.next(at("2026-10-26T08:00"), MARGIN)).contains(
                new OpeningHours.Opening(LocalDate.of(2026, 10, 26), LocalTime.of(10, 0), LocalTime.of(14, 0), false));
    }

    @Test
    void deNocheYEnDomingoPrometeElSiguienteDiaAbierto() {
        assertThat(HOURS.next(at("2026-10-26T21:00"), MARGIN)).contains(
                new OpeningHours.Opening(LocalDate.of(2026, 10, 27), LocalTime.of(10, 0), LocalTime.of(14, 0), false));
        assertThat(HOURS.next(at("2026-10-25T12:00"), MARGIN)).contains(
                new OpeningHours.Opening(LocalDate.of(2026, 10, 26), LocalTime.of(10, 0), LocalTime.of(14, 0), false));
    }

    @Test
    void unDiaCerradoSeSalta() {
        assertThat(HOURS.next(at("2026-10-28T21:00"), MARGIN)).contains(
                new OpeningHours.Opening(LocalDate.of(2026, 10, 30), LocalTime.of(10, 0), LocalTime.of(14, 0), false));
        assertThat(HOURS.next(at("2026-10-29T11:00"), MARGIN)).get().extracting(OpeningHours.Opening::date)
                .isEqualTo(LocalDate.of(2026, 10, 30));
    }

    @Test
    void justoALaHoraDeAbrirCuentaComoAbierto() {
        assertThat(HOURS.next(at("2026-10-26T10:00"), MARGIN)).get().extracting(OpeningHours.Opening::open).isEqualTo(false);
        assertThat(HOURS.next(at("2026-10-26T10:00:01"), MARGIN)).get().extracting(OpeningHours.Opening::open).isEqualTo(true);
    }

    @Test
    void sinNingunDiaAbiertoEnTresSemanasNoPrometeNada() {
        OpeningHours closed = new OpeningHours(Map.of(DayOfWeek.MONDAY, List.of(TimeRange.parse("10:00-14:00"))),
                Set.of(LocalDate.of(2026, 10, 26), LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 9),
                        LocalDate.of(2026, 11, 16)));

        assertThat(closed.next(at("2026-10-26T11:00"), MARGIN)).isEmpty();
    }

    @Test
    void unHorarioVacioOSolapadoNoVale() {
        assertThatThrownBy(() -> new OpeningHours(Map.of(), Set.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OpeningHours(Map.of(DayOfWeek.MONDAY,
                List.of(TimeRange.parse("10:00-14:00"), TimeRange.parse("13:00-18:00"))), Set.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("solapados");
    }

    private static ZonedDateTime at(String local) {
        return ZonedDateTime.of(java.time.LocalDateTime.parse(local), MADRID);
    }
}
