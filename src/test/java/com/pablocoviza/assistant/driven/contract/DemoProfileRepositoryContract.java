package com.pablocoviza.assistant.driven.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.DemoProfileRepository;
import com.pablocoviza.assistant.domain.model.DemoProfile;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Lo que cualquier implementación de DemoProfileRepository tiene que cumplir (docs/demo-por-contacto.md). */
public abstract class DemoProfileRepositoryContract {

    /** Una hora con milisegundos: Firestore guarda hasta microsegundos, y el perfil vuelve con la misma. */
    private static final Instant UPLOADED = Instant.parse("2026-11-05T10:15:30.123Z");

    /** Un id nuevo por prueba: el emulador de Firestore es compartido. */
    private final String id = "t" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);

    protected abstract DemoProfileRepository repository();

    @Test
    void unIdSinPerfilNoDaNada() {
        assertThat(repository().find(id)).isEmpty();
    }

    @Test
    void guardaElPerfilTalCualConAcentosYSaltosDeLinea() {
        DemoProfileRepository repository = repository();
        String yaml = """
                assistant:
                  businesses:
                    - id: %s
                      name: Peluquería Lola
                      instructions: |
                        Corte mujer: 45 min, 25 €
                        «Hola», dice el cliente.
                """.formatted(id);

        repository.save(new DemoProfile(id, 1, yaml, UPLOADED));

        assertThat(repository.find(id)).contains(new DemoProfile(id, 1, yaml, UPLOADED));
    }

    /** La hora de la subida vuelve tal cual: de ella se cuenta cuándo caduca el perfil. */
    @Test
    void laHoraDeLaSubidaVuelveTalCual() {
        DemoProfileRepository repository = repository();

        repository.save(new DemoProfile(id, 1, "Uno.", UPLOADED));

        assertThat(repository.find(id)).hasValueSatisfying(profile -> assertThat(profile.updatedAt()).isEqualTo(UPLOADED));
    }

    /** Subirlo otra vez sustituye también la hora de la subida: es lo que renueva el perfil. */
    @Test
    void guardarOtraVezSustituyeElPerfilEnteroConSuHora() {
        DemoProfileRepository repository = repository();
        repository.save(new DemoProfile(id, 1, "Versión uno.", UPLOADED));
        Instant later = UPLOADED.plus(Duration.ofDays(29));

        repository.save(new DemoProfile(id, 2, "Versión dos.", later));

        assertThat(repository.find(id)).contains(new DemoProfile(id, 2, "Versión dos.", later));
    }

    @Test
    void cadaPerfilTieneElSuyo() {
        DemoProfileRepository repository = repository();
        String other = id + "-b";

        repository.save(new DemoProfile(id, 1, "Uno.", UPLOADED));
        repository.save(new DemoProfile(other, 5, "Otro.", UPLOADED.plusSeconds(1)));

        assertThat(repository.find(id)).contains(new DemoProfile(id, 1, "Uno.", UPLOADED));
        assertThat(repository.find(other)).contains(new DemoProfile(other, 5, "Otro.", UPLOADED.plusSeconds(1)));
        assertThat(repository.find(id + "-c")).isEmpty();
    }
}
