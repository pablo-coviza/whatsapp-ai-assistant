package com.pablocoviza.assistant.driven.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.ContactSaltRepository;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Lo que cualquier implementación de ContactSaltRepository tiene que cumplir. */
public abstract class ContactSaltRepositoryContract {

    protected abstract ContactSaltRepository repository();

    @Test
    void laSalDeUnContactoNoCambiaUnaVezCreada() {
        ContactSaltRepository repository = repository();
        String id = "contacto-" + UUID.randomUUID();

        byte[] first = repository.saltFor(id, salt(1));

        assertThat(first).isEqualTo(salt(1));
        assertThat(repository.saltFor(id, salt(2))).isEqualTo(salt(1));
        assertThat(repository.saltFor(id + "-otro", salt(3))).isEqualTo(salt(3));
    }

    @Test
    void conPrimerosMensajesSimultaneosTodosRecibenLaMismaSal() throws Exception {
        ContactSaltRepository repository = repository();
        String id = "contacto-" + UUID.randomUUID();
        AtomicInteger seed = new AtomicInteger();

        List<byte[]> results = UsageRepositoryContract.runConcurrently(20,
                () -> repository.saltFor(id, salt(seed.incrementAndGet())));

        assertThat(results).allSatisfy(salt -> assertThat(salt).isEqualTo(results.getFirst()));
    }

    private static byte[] salt(int seed) {
        byte[] salt = new byte[32];
        Arrays.fill(salt, (byte) seed);
        return salt;
    }
}
