package com.pablocoviza.assistant.driven.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.ContactActivityRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Lo que cualquier implementación de ContactActivityRepository tiene que cumplir. */
public abstract class ContactActivityRepositoryContract {

    private static final Instant T0 = Instant.parse("2026-10-26T17:00:00Z");

    private final BusinessId business = new BusinessId("negocio-" + UUID.randomUUID().toString().substring(0, 8));
    private final ContactPseudonym contact = new ContactPseudonym(UUID.randomUUID().toString().replace("-", "").substring(0, 22));

    protected abstract ContactActivityRepository repository();

    @Test
    void sinMensajesNoHayHora() {
        assertThat(repository().lastInboundAt(business, contact)).isEmpty();
    }

    @Test
    void guardaLaHoraDelUltimoMensajeYSoloAvanza() {
        ContactActivityRepository repository = repository();

        repository.touch(business, contact, T0);
        assertThat(repository.lastInboundAt(business, contact)).contains(T0);

        repository.touch(business, contact, T0.plusSeconds(3600));
        assertThat(repository.lastInboundAt(business, contact)).contains(T0.plusSeconds(3600));

        // Un reenvío viejo de Meta no la atrasa.
        repository.touch(business, contact, T0.plusSeconds(60));
        assertThat(repository.lastInboundAt(business, contact)).contains(T0.plusSeconds(3600));
    }

    @Test
    void cadaNegocioYContactoTieneLaSuya() {
        ContactActivityRepository repository = repository();

        repository.touch(business, contact, T0);

        assertThat(repository.lastInboundAt(new BusinessId("otro-" + business.value()), contact)).isEmpty();
        assertThat(repository.lastInboundAt(business, new ContactPseudonym("x" + contact.value().substring(1)))).isEmpty();
    }
}
