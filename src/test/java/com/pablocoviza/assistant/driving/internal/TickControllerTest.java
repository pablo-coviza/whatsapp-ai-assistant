package com.pablocoviza.assistant.driving.internal;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pablocoviza.assistant.application.service.booking.ReminderService;
import com.pablocoviza.assistant.driven.memory.ConfiguredBusinessRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryAgenda;
import com.pablocoviza.assistant.driven.memory.InMemoryConsentRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryContactActivityRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryUsageRepository;
import com.pablocoviza.assistant.support.FakeTelemetry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Sin el token de la cuenta del planificador, el tick no hace nada y contesta 401. */
class TickControllerTest {

    private final ReminderService reminders = new ReminderService(new InMemoryAgenda(),
            new ConfiguredBusinessRepository(List.of()), new InMemoryConsentRepository(),
            new InMemoryContactActivityRepository(), new InMemoryUsageRepository(), (b, to, text) -> {
                throw new IllegalStateException("sin citas no se envía nada");
            }, new FakeTelemetry(), Clock.fixed(Instant.parse("2026-10-26T17:00:00Z"), ZoneId.of("UTC")),
            ZoneId.of("Europe/Madrid"), Duration.ofHours(23));
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new TickController("bueno"::equals, reminders)).build();

    @Test
    void sinTokenOConOtroNoHaceNada() throws Exception {
        mvc.perform(post("/internal/tick")).andExpect(status().isUnauthorized());
        mvc.perform(post("/internal/tick").header(HttpHeaders.AUTHORIZATION, "Bearer malo")).andExpect(status().isUnauthorized());
        mvc.perform(post("/internal/tick").header(HttpHeaders.AUTHORIZATION, "bueno")).andExpect(status().isUnauthorized());
    }

    @Test
    void conElTokenCorreElTickYDiceCuantosSalieron() throws Exception {
        mvc.perform(post("/internal/tick").header(HttpHeaders.AUTHORIZATION, "Bearer bueno"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"enviados\":0,\"errores\":0}"));
    }
}
