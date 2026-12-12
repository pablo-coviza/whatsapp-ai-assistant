package com.pablocoviza.assistant.driven.memory;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Los negocios de la ficha y cómo se buscan; findByWabaId une un account_update de Meta con su negocio. */
class ConfiguredBusinessRepositoryTest {

    private static Business business(String id, String phoneNumberId, String wabaId) {
        return new Business(new BusinessId(id), id, phoneNumberId, "i", "f", null, Duration.ofHours(12), null, null, null, null,
                wabaId);
    }

    @Test
    void sinNingunNegocioConEsaCuentaNoHayNinguno() {
        ConfiguredBusinessRepository repository = new ConfiguredBusinessRepository(List.of(
                business("nora", "1", "100000000000999"), business("sin-cuenta", "2", null)));

        assertThat(repository.findByWabaId("999999")).isEmpty();
        assertThat(repository.findByWabaId("")).isEmpty();
        assertThat(repository.findByWabaId(null)).isEmpty();
    }

    @Test
    void conUnNegocioDevuelveSoloEse() {
        Business nora = business("nora", "1", "100000000000999");
        ConfiguredBusinessRepository repository = new ConfiguredBusinessRepository(List.of(
                nora, business("otro", "2", "555555555"), business("sin-cuenta", "3", null)));

        assertThat(repository.findByWabaId("100000000000999")).containsExactly(nora);
    }

    @Test
    void conDosNegociosEnLaMismaCuentaDevuelveLosDos() {
        Business nora = business("nora", "1", "100000000000999");
        Business norte = business("norte", "2", "100000000000999");
        ConfiguredBusinessRepository repository = new ConfiguredBusinessRepository(List.of(
                nora, norte, business("otro", "3", "555555555")));

        assertThat(repository.findByWabaId("100000000000999")).containsExactlyInAnyOrder(nora, norte);
    }

    @Test
    void elWabaIdEnBlancoEsComoNoTenerlo() {
        assertThat(business("nora", "1", "  ").wabaId()).isNull();
    }

    @Test
    void lasOtrasBusquedasSiguenIgual() {
        Business nora = business("nora", "1", "100000000000999");
        ConfiguredBusinessRepository repository = new ConfiguredBusinessRepository(List.of(nora));

        assertThat(repository.findByPhoneNumberId("1")).contains(nora);
        assertThat(repository.findById(new BusinessId("nora"))).contains(nora);
    }
}
