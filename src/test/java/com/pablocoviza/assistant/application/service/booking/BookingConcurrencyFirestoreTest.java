package com.pablocoviza.assistant.application.service.booking;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreOptions;
import com.pablocoviza.assistant.application.service.booking.BookingService.Reply;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.BookingStep;
import com.pablocoviza.assistant.domain.agenda.AgendaCustomer;
import com.pablocoviza.assistant.domain.agenda.Appointment;
import com.pablocoviza.assistant.domain.agenda.Interval;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.IncomingMessage.Choice;
import com.pablocoviza.assistant.domain.model.OutgoingMessage;
import com.pablocoviza.assistant.driven.firestore.FirestoreAgenda;
import com.pablocoviza.assistant.driven.firestore.FirestoreProposalRepository;
import com.pablocoviza.assistant.driven.firestore.FirestoreUsageRepository;
import com.pablocoviza.assistant.support.AgendaFixtures;
import com.pablocoviza.assistant.driven.memory.InMemoryConsentRepository;
import com.pablocoviza.assistant.support.FakeTelemetry;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * I6 contra el emulador de Firestore (plan, N2): 50 hilos confirman el mismo hueco desde 2 propuestas, con 25
 * pulsaciones cada una, a la vez. Sale exactamente 1 cita, 1 «Hecho», 1 «ocupado» y ninguna excepción.
 */
@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
class BookingConcurrencyFirestoreTest {

    private static final Firestore FIRESTORE = FirestoreOptions.getDefaultInstance().toBuilder()
            .setProjectId("asistente-test").build().getService();
    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");

    @AfterAll
    static void close() throws Exception {
        FIRESTORE.close();
    }

    @Test
    void cincuentaPulsacionesSobreElMismoHuecoDanUnaSolaCita() throws Exception {
        // Un negocio nuevo en cada ejecución: el emulador guarda lo de las anteriores.
        BusinessId id = new BusinessId("centro-" + UUID.randomUUID().toString().substring(0, 8));
        Business business = new Business(id, "Barbería Centro", "1", "Eres el asistente.", "Luego te escribimos.", null, null,
                AgendaFixtures.barberiaCentro());
        Clock clock = Clock.fixed(Instant.parse("2026-10-26T08:00:00Z"), MADRID);
        FakeTelemetry telemetry = new FakeTelemetry();
        FirestoreAgenda agenda = new FirestoreAgenda(FIRESTORE);
        BookingService service = new BookingService(agenda, new FirestoreProposalRepository(FIRESTORE),
                new FirestoreUsageRepository(FIRESTORE, clock), (b, notice) -> { }, new InMemoryConsentRepository(), telemetry, clock, MADRID);
        AgendaCustomer lucia = customer("34600000001");
        AgendaCustomer pedro = customer("34600000002");
        String luciaConfirm = confirmOf(service.onChoice(business, lucia, list("v1|hora|s01|2026-10-27T1030"), "v1:aaaaaaaaaaaaaaaaaaaaaa").orElseThrow());
        String pedroConfirm = confirmOf(service.onChoice(business, pedro, list("v1|hora|s02|2026-10-27T1015"), "v1:bbbbbbbbbbbbbbbbbbbbbb").orElseThrow());

        CountDownLatch start = new CountDownLatch(1);
        List<Future<Reply>> futures = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(50)) {
            for (int i = 0; i < 50; i++) {
                AgendaCustomer who = i % 2 == 0 ? lucia : pedro;
                String confirm = i % 2 == 0 ? luciaConfirm : pedroConfirm;
                String ref = "v1:%022d".formatted(i);
                futures.add(executor.submit(() -> {
                    start.await();
                    return service.onChoice(business, who, new Choice(confirm, Choice.Source.BUTTON), ref).orElseThrow();
                }));
            }
            start.countDown();
            List<OutgoingMessage> replies = new ArrayList<>();
            for (Future<Reply> future : futures) {
                OutgoingMessage message = future.get().message();
                if (message != null) {
                    replies.add(message);
                }
            }

            assertThat(replies).hasSize(2);
            assertThat(telemetry.of(TelemetryEvent.Booking.class)).extracting(TelemetryEvent.Booking::step)
                    .filteredOn(step -> step == BookingStep.HECHA || step == BookingStep.HUECO_OCUPADO)
                    .containsExactlyInAnyOrder(BookingStep.HECHA, BookingStep.HUECO_OCUPADO);
        }
        LocalDate tuesday = LocalDate.of(2026, 10, 27);
        Interval day = new Interval(tuesday.atStartOfDay(MADRID).toInstant(), tuesday.plusDays(1).atStartOfDay(MADRID).toInstant());
        assertThat(agenda.busy(id, "p01", day)).hasSize(1);
        List<Appointment> booked = new ArrayList<>(agenda.upcoming(id, lucia, clock.instant()));
        booked.addAll(agenda.upcoming(id, pedro, clock.instant()));
        assertThat(booked).hasSize(1);
    }

    private static String confirmOf(Reply reply) {
        return ((OutgoingMessage.Buttons) reply.message()).buttons().getFirst().id();
    }

    private static Choice list(String id) {
        return new Choice(id, Choice.Source.LIST);
    }

    private static AgendaCustomer customer(String phone) {
        String pseudonym = (UUID.randomUUID().toString().replace("-", "")).substring(0, 22);
        return new AgendaCustomer(new ContactPseudonym(pseudonym), new ContactId(phone));
    }
}
