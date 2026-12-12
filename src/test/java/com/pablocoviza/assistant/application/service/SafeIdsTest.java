package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Los ids de Meta en el log: en grupos de cuatro, para que nunca haya 9 dígitos seguidos. */
class SafeIdsTest {

    @Test
    void unIdSeEscribeEnGruposDeCuatroConGuiones() {
        assertThat(SafeIds.grouped("100000000000999")).isEqualTo("1000-0000-0000-999");
        assertThat(SafeIds.grouped("1000000000000005")).isEqualTo("1000-0000-0000-0005");
        assertThat(SafeIds.grouped("1234")).isEqualTo("1234");
        assertThat(SafeIds.grouped("12345")).isEqualTo("1234-5");
    }

    @Test
    void soloQuedanLosDigitosYComoMucho32() {
        assertThat(SafeIds.grouped(" 1000 0000\n<b>00</b>00999 ")).isEqualTo("1000-0000-0000-999");
        assertThat(SafeIds.grouped("9".repeat(100))).isEqualTo(("9999-".repeat(8)).substring(0, 39));
        assertThat(SafeIds.grouped("9".repeat(100))).doesNotContainPattern("\\d{5,}");
    }

    @Test
    void sinNingunDigitoEsUnGuion() {
        assertThat(SafeIds.grouped(null)).isEqualTo("-");
        assertThat(SafeIds.grouped("")).isEqualTo("-");
        assertThat(SafeIds.grouped("sin número")).isEqualTo("-");
    }
}
