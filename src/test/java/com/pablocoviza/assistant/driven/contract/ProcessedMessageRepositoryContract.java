package com.pablocoviza.assistant.driven.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.ProcessedMessageRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Lo que cualquier implementación de ProcessedMessageRepository tiene que cumplir. */
public abstract class ProcessedMessageRepositoryContract {

    protected abstract ProcessedMessageRepository repository();

    @Test
    void unMensajeSoloSeRegistraUnaVez() {
        ProcessedMessageRepository repository = repository();
        String id = "wamid." + UUID.randomUUID();

        assertThat(repository.registerIfNew(id, Instant.now())).isTrue();
        assertThat(repository.registerIfNew(id, Instant.now())).isFalse();
        assertThat(repository.registerIfNew(id + "-otro", Instant.now())).isTrue();
    }

    @Test
    void conReenviosSimultaneosSoloUnoSeProcesa() throws Exception {
        ProcessedMessageRepository repository = repository();
        String id = "wamid." + UUID.randomUUID();

        List<Boolean> results = UsageRepositoryContract.runConcurrently(20, () -> repository.registerIfNew(id, Instant.now()));

        assertThat(results).filteredOn(Boolean::booleanValue).hasSize(1);
    }

    @Test
    void sabeSiUnaReferenciaEstaRegistradaSinRegistrarla() {
        ProcessedMessageRepository repository = repository();
        String id = "wamid." + UUID.randomUUID();

        assertThat(repository.isRegistered(id)).isFalse();
        assertThat(repository.isRegistered(id)).as("preguntar no registra").isFalse();
        assertThat(repository.registerIfNew(id, Instant.now())).isTrue();
        assertThat(repository.isRegistered(id)).isTrue();
    }
}
