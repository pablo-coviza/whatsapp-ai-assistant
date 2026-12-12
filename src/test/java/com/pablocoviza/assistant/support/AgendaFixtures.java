package com.pablocoviza.assistant.support;

import com.pablocoviza.assistant.domain.agenda.AgendaSettings;
import com.pablocoviza.assistant.domain.agenda.BookableService;
import com.pablocoviza.assistant.domain.agenda.Professional;
import com.pablocoviza.assistant.domain.agenda.TimeRange;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** La agenda de Barbería Centro en staging (config/barberia-centro-staging.yml), para los tests. */
public final class AgendaFixtures {

    public static final BusinessId CENTRO = new BusinessId("barberia-centro");
    public static final String PHONE_NUMBER_ID = "1234567890";

    private AgendaFixtures() {
    }

    public static AgendaSettings barberiaCentro() {
        return barberiaCentro(Set.of(), 2, 3);
    }

    public static AgendaSettings barberiaCentro(Set<LocalDate> closed, int maxUpcoming, int maxActionsPerDay) {
        return barberiaCentro(closed, maxUpcoming, maxActionsPerDay, List.of(
                service("s01", "Corte caballero", 30, "15", "corte", "cortar", "cortarme", "cortarle", "cortas",
                        "cortáis", "corte de pelo", "pelar", "pelarme", "pelado"),
                service("s02", "Corte y barba", 40, "20", "pelo y barba", "corte de pelo y barba", "barba y corte",
                        "barba y pelo", "corte con barba"),
                service("s03", "Corte de niño", 30, "12", "niño", "niña", "niños", "crío", "cría", "hijo", "hija",
                        "peque", "infantil"),
                service("s04", "Barba", 15, "10", "afeitado", "afeitar", "afeitarme", "arreglo de barba"),
                service("s05", "Mechas", 50, "45", "mecha", "reflejos"),
                service("s06", "Color", 50, "70", "tinte", "teñir", "teñirme", "teñido")));
    }

    /** La agenda de CENTRO con otros servicios. */
    public static AgendaSettings withServices(List<BookableService> services) {
        return barberiaCentro(Set.of(), 2, 3, services);
    }

    /** La misma agenda con dos profesionales con nombre (Marc, p01, y Laura, p02) y 30 días de retención. */
    public static AgendaSettings withProfessionals() {
        AgendaSettings centro = barberiaCentro();
        return new AgendaSettings(centro.address(), List.of(new Professional("p01", "Marc"), new Professional("p02", "Laura")),
                centro.services(), centro.hours(), centro.closedDates(), centro.step(), centro.buffer(), centro.minNotice(), centro.horizonDays(),
                centro.maxUpcoming(), centro.maxActionsPerDay(), centro.proposalTtl(), Duration.ofDays(30));
    }

    private static AgendaSettings barberiaCentro(Set<LocalDate> closed, int maxUpcoming, int maxActionsPerDay,
            List<BookableService> services) {
        List<TimeRange> weekday = List.of(TimeRange.parse("10:00-14:00"), TimeRange.parse("15:30-20:00"));
        return new AgendaSettings(
                "Calle Inventada, 1, 46000 Valencia",
                "p01",
                services,
                Map.of(
                        DayOfWeek.MONDAY, weekday,
                        DayOfWeek.TUESDAY, weekday,
                        DayOfWeek.WEDNESDAY, weekday,
                        DayOfWeek.THURSDAY, weekday,
                        DayOfWeek.FRIDAY, weekday,
                        DayOfWeek.SATURDAY, List.of(TimeRange.parse("10:00-14:00"), TimeRange.parse("14:30-20:00"))),
                closed,
                Duration.ofMinutes(15),
                Duration.ZERO,
                Duration.ofHours(1),
                14,
                maxUpcoming,
                maxActionsPerDay,
                Duration.ofMinutes(15));
    }

    public static Business business(AgendaSettings agenda) {
        return new Business(CENTRO, "Barbería Centro", PHONE_NUMBER_ID, "Eres el asistente de Barbería Centro.",
                "Ahora mismo no te puedo contestar bien.", null, null, agenda);
    }

    private static BookableService service(String id, String name, int minutes, String price, String... aliases) {
        return new BookableService(id, name, Duration.ofMinutes(minutes), new BigDecimal(price), List.of(aliases));
    }
}
