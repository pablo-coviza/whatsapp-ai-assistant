package com.pablocoviza.assistant.application.service.booking;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class BookingChoiceTest {

    private static final String PROPOSAL = "Q2f9xT_k3LmZ0aB7c-RwYe";
    private static final LocalDate DAY = LocalDate.of(2026, 10, 27);

    @Test
    void cadaIdSeLeeComoSeEscribe() {
        List<BookingChoice> choices = List.of(
                new BookingChoice.ShowServices(),
                new BookingChoice.ShowServices(9),
                new BookingChoice.ShowMine(),
                new BookingChoice.Request("s01", BookingRequest.When.ANY, "p02"),
                new BookingChoice.Days("s01", DAY, "p02"),
                new BookingChoice.Hours("s01", DAY, null, "p02"),
                new BookingChoice.Hours("s01", DAY, LocalTime.of(13, 15), "p02"),
                new BookingChoice.Hour("s01", LocalDateTime.of(DAY, LocalTime.of(10, 30)), "p02"),
                new BookingChoice.Days("s01", DAY),
                new BookingChoice.Hours("s01", DAY, null),
                new BookingChoice.Hours("s01", DAY, LocalTime.of(13, 15)),
                new BookingChoice.Hour("s01", LocalDateTime.of(DAY, LocalTime.of(10, 30))),
                new BookingChoice.ChangeDays(PROPOSAL, DAY),
                new BookingChoice.ChangeHours(PROPOSAL, DAY, null),
                new BookingChoice.ChangeHours(PROPOSAL, DAY, LocalTime.of(9, 5)),
                new BookingChoice.ChangeHour(PROPOSAL, LocalDateTime.of(DAY, LocalTime.of(19, 45))),
                new BookingChoice.Confirm(PROPOSAL),
                new BookingChoice.Discard(PROPOSAL),
                new BookingChoice.Detail(PROPOSAL),
                new BookingChoice.StartChange(PROPOSAL),
                new BookingChoice.StartCancel(PROPOSAL),
                new BookingChoice.Attend(PROPOSAL),
                new BookingChoice.ReminderAnswer(true),
                new BookingChoice.ReminderAnswer(false));

        for (BookingChoice choice : choices) {
            assertThat(BookingChoice.parse(choice.id())).as(choice.id()).contains(choice);
            assertThat(choice.id().length()).as("id de fila de WhatsApp").isLessThanOrEqualTo(200);
        }
        assertThat(new BookingChoice.Hour("s01", LocalDateTime.of(DAY, LocalTime.of(10, 30))).id())
                .isEqualTo("v1|hora|s01|2026-10-27T1030");
        assertThat(new BookingChoice.Hour("s01", LocalDateTime.of(DAY, LocalTime.of(10, 30)), "p02").id())
                .as("el profesional pedido va al final; sin él, el id de siempre")
                .isEqualTo("v1|hora|s01|2026-10-27T1030|p02");
        assertThat(BookingChoice.parse("v1|hora|s01|2026-10-27T1030|P02")).isEmpty();
        assertThat(BookingChoice.parse("v1|menu|pedir|0")).isEmpty();
        assertThat(new BookingChoice.Attend(PROPOSAL).id()).isEqualTo("v1|asiste|" + PROPOSAL);
        assertThat(new BookingChoice.ReminderAnswer(true).id()).isEqualTo("v1|rec|si");
        assertThat(BookingChoice.parse("v1|rec|quiza")).isEmpty();
        assertThat(BookingChoice.parse("v1|asiste|")).isEmpty();
    }

    @Test
    void cualquierOtraCosaNoEsUnaOpcion() {
        for (String id : List.of("", "v1", "v2|menu|pedir", "v1|menu|otra", "v1|ok|corto", "v1|ok|" + PROPOSAL + "|x",
                "v1|hora|s01|2026-02-30T1030", "v1|hora|s01|2026-10-27T2460", "v1|hora|S01|2026-10-27T1030",
                "v1|dia|s01|27/10/2026", "v1|cita|" + "x".repeat(65), "v1|cita|a b", "v1|camb|", "v1|desconocido|x",
                "v1|hora|s01|2026-10-27", "x".repeat(300))) {
            assertThat(BookingChoice.parse(id)).as(id).isEmpty();
        }
        assertThat(BookingChoice.parse(null)).isEmpty();
    }
}
