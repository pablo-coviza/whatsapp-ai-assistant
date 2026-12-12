package com.pablocoviza.assistant.driven.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.BusinessPauseRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Lo que cualquier implementación de BusinessPauseRepository tiene que cumplir (docs/panel-negocio.md). */
public abstract class BusinessPauseRepositoryContract {

    private static final Instant T0 = Instant.parse("2026-10-28T08:00:00Z");

    private final BusinessId business = new BusinessId("negocio-" + UUID.randomUUID().toString().substring(0, 8));

    protected abstract BusinessPauseRepository repository();

    @Test
    void sinPausaNoHayNada() {
        assertThat(repository().pausedUntil(business)).isEmpty();
    }

    @Test
    void guardaHastaCuandoYLaUltimaManda() {
        BusinessPauseRepository repository = repository();

        repository.pause(business, T0.plusSeconds(3600));
        assertThat(repository.pausedUntil(business)).contains(T0.plusSeconds(3600));

        // A diferencia de la pausa de un contacto, aquí manda lo último que dijo el negocio, también si acorta.
        repository.pause(business, T0.plusSeconds(60));
        assertThat(repository.pausedUntil(business)).contains(T0.plusSeconds(60));
    }

    @Test
    void reanudarLaQuitaYCadaNegocioTieneLaSuya() {
        BusinessPauseRepository repository = repository();
        BusinessId other = new BusinessId("otro-" + business.value());

        repository.pause(business, T0.plusSeconds(3600));
        assertThat(repository.pausedUntil(other)).isEmpty();

        repository.resume(business);
        assertThat(repository.pausedUntil(business)).isEmpty();
        repository.resume(business);
    }
}
