package com.pablocoviza.assistant.driven.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.ConversationRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.ConversationTurn;
import com.pablocoviza.assistant.domain.model.ConversationTurn.Speaker;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Lo que cualquier implementación de ConversationRepository tiene que cumplir. */
public abstract class ConversationRepositoryContract {

    /** A segundos, que es lo que guarda Firestore; y de hoy, para que la caducidad quede por delante. */
    private final Instant t0 = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private final Instant expireAt = t0.plus(Duration.ofHours(24));
    private final Instant forgetBefore = t0.minus(Duration.ofHours(24));
    private final BusinessId business = new BusinessId("negocio-" + UUID.randomUUID().toString().substring(0, 8));
    private final ContactPseudonym contact = new ContactPseudonym(UUID.randomUUID().toString().replace("-", "").substring(0, 22));

    protected abstract ConversationRepository repository();

    @Test
    void sinNadaGuardadoNoHayTurnos() {
        assertThat(repository().recent(business, contact, t0.minusSeconds(3600))).isEmpty();
    }

    @Test
    void guardaLosTurnosYLosDevuelvePorOrden() {
        ConversationRepository repository = repository();
        ConversationTurn question = new ConversationTurn(Speaker.CLIENTE, "¿Cuánto cuesta un facial? 30 €", t0);
        ConversationTurn answer = new ConversationTurn(Speaker.ASISTENTE, "Treinta euros.", t0.plusSeconds(1));

        repository.append(business, contact, List.of(question, answer), 8, forgetBefore, expireAt);
        repository.append(business, contact, List.of(new ConversationTurn(Speaker.CLIENTE, "¿Y con masaje?", t0.plusSeconds(60))),
                8, forgetBefore, expireAt);

        assertThat(repository.recent(business, contact, t0.minusSeconds(3600))).containsExactly(question, answer,
                new ConversationTurn(Speaker.CLIENTE, "¿Y con masaje?", t0.plusSeconds(60)));
    }

    /** Lo que vino de una nota de voz se recuerda con su marca; lo demás queda como siempre. */
    @Test
    void recuerdaQueUnTurnoVinoDeUnaNotaDeVoz() {
        ConversationRepository repository = repository();
        ConversationTurn spoken = new ConversationTurn(Speaker.CLIENTE, "¿Abrís los sábados?", t0, true);
        ConversationTurn answer = new ConversationTurn(Speaker.ASISTENTE, "Sí, de 9 a 14.", t0.plusSeconds(1));
        ConversationTurn written = new ConversationTurn(Speaker.CLIENTE, "Gracias", t0.plusSeconds(60));

        repository.append(business, contact, List.of(spoken, answer, written), 8, forgetBefore, expireAt);

        assertThat(repository.recent(business, contact, t0.minusSeconds(3600))).containsExactly(spoken, answer, written);
        assertThat(repository.recent(business, contact, t0.minusSeconds(3600))).extracting(ConversationTurn::voice)
                .containsExactly(true, false, false);
    }

    @Test
    void soloConservaLosUltimos() {
        ConversationRepository repository = repository();

        for (int i = 1; i <= 5; i++) {
            repository.append(business, contact, List.of(new ConversationTurn(Speaker.CLIENTE, "mensaje " + i, t0.plusSeconds(i))),
                    3, forgetBefore, expireAt);
        }

        assertThat(repository.recent(business, contact, t0.minusSeconds(3600))).extracting(ConversationTurn::text)
                .containsExactly("mensaje 3", "mensaje 4", "mensaje 5");
    }

    @Test
    void loAnteriorASinceNoSale() {
        ConversationRepository repository = repository();
        repository.append(business, contact, List.of(
                new ConversationTurn(Speaker.CLIENTE, "ayer", t0.minus(Duration.ofHours(30))),
                new ConversationTurn(Speaker.ASISTENTE, "hoy", t0)), 8, forgetBefore, expireAt);

        assertThat(repository.recent(business, contact, t0.minus(Duration.ofHours(24)))).extracting(ConversationTurn::text)
                .containsExactly("hoy");
    }

    /**
     * Un contacto que escribe cada 20 horas renueva la caducidad del documento cada vez: lo que ya tiene más de un día
     * se borra al escribir, no basta con no enseñarlo.
     */
    @Test
    void alEscribirSeBorraLoQueYaHaCaducado() {
        ConversationRepository repository = repository();
        repository.append(business, contact, List.of(
                new ConversationTurn(Speaker.CLIENTE, "hace 40 horas", t0.minus(Duration.ofHours(40)), true),
                new ConversationTurn(Speaker.CLIENTE, "hace 20 horas", t0.minus(Duration.ofHours(20)))),
                8, t0.minus(Duration.ofHours(44)), t0.plus(Duration.ofHours(4)));

        repository.append(business, contact, List.of(new ConversationTurn(Speaker.CLIENTE, "ahora", t0)), 8, forgetBefore, expireAt);

        assertThat(repository.recent(business, contact, Instant.EPOCH)).extracting(ConversationTurn::text)
                .containsExactly("hace 20 horas", "ahora");
    }

    @Test
    void cadaNegocioYContactoTieneLaSuya() {
        ConversationRepository repository = repository();
        repository.append(business, contact, List.of(new ConversationTurn(Speaker.CLIENTE, "hola", t0)), 8, forgetBefore, expireAt);

        assertThat(repository.recent(new BusinessId("otro-" + business.value()), contact, t0.minusSeconds(60))).isEmpty();
        assertThat(repository.recent(business, new ContactPseudonym("x" + contact.value().substring(1)), t0.minusSeconds(60)))
                .isEmpty();
    }

    @Test
    void conEscriturasSimultaneasNoSePierdeNingunTurno() throws Exception {
        ConversationRepository repository = repository();
        AtomicInteger next = new AtomicInteger();

        List<Integer> done = UsageRepositoryContract.runConcurrently(8, () -> {
            int i = next.incrementAndGet();
            repository.append(business, contact, List.of(new ConversationTurn(Speaker.CLIENTE, "mensaje " + i, t0.plusSeconds(i))),
                    20, forgetBefore, expireAt);
            return i;
        });

        assertThat(done).hasSize(8);
        assertThat(repository.recent(business, contact, t0.minusSeconds(60))).hasSize(8);
    }
}
