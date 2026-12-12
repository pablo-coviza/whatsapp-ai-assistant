package com.pablocoviza.assistant.application.service.booking;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import org.junit.jupiter.api.Test;

class CalendarTextTest {

    @Test
    void fechasEnEspanolCalculadasPorElCodigo() {
        assertThat(CalendarText.longDate(LocalDate.of(2026, 10, 22), LocalDate.of(2026, 10, 20))).isEqualTo("jueves 22 de octubre");
        assertThat(CalendarText.longDate(LocalDate.of(2027, 1, 4), LocalDate.of(2026, 12, 28)))
                .isEqualTo("lunes 4 de enero de 2027");
        assertThat(CalendarText.dayMonth(LocalDate.of(2026, 11, 1))).isEqualTo("domingo 1 de noviembre");
        assertThat(CalendarText.dayTitle(LocalDate.of(2026, 10, 22))).isEqualTo("Jueves 22 de octubre");
        assertThat(CalendarText.dayTitle(LocalDate.of(2026, 9, 30))).isEqualTo("Miércoles 30 de sept.");
        assertThat(CalendarText.shortDate(LocalDate.of(2026, 10, 27))).isEqualTo("Mar 27 oct");
        assertThat(CalendarText.time(LocalTime.of(9, 5))).isEqualTo("09:05");
    }

    /** El título de una fila de lista de WhatsApp admite 24 caracteres: todas las fechas de dos años caben. */
    @Test
    void todosLosTitulosDeDiaCabenEnUnaFila() {
        LocalDate.of(2026, 1, 1).datesUntil(LocalDate.of(2028, 1, 1)).forEach(date -> {
            assertThat(CalendarText.dayTitle(date).length()).as(date.toString()).isLessThanOrEqualTo(24);
            assertThat((CalendarText.shortDate(date) + ", 10:30").length()).as(date.toString()).isLessThanOrEqualTo(24);
        });
    }

    @Test
    void preciosYDuraciones() {
        assertThat(CalendarText.price(new BigDecimal("15"))).isEqualTo("15 €");
        assertThat(CalendarText.price(new BigDecimal("15.00"))).isEqualTo("15 €");
        assertThat(CalendarText.price(new BigDecimal("12.5"))).isEqualTo("12,50 €");
        assertThat(CalendarText.duration(Duration.ofMinutes(15))).isEqualTo("15 min");
        assertThat(CalendarText.duration(Duration.ofMinutes(60))).isEqualTo("1 h");
        assertThat(CalendarText.duration(Duration.ofMinutes(75))).isEqualTo("1 h 15 min");
    }
}
