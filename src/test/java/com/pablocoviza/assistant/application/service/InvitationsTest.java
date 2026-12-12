package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.application.service.Invitations.Invitation;
import com.pablocoviza.assistant.domain.model.BusinessId;
import java.time.Instant;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class InvitationsTest {

    private static final byte[] KEY = key(7);
    /** Vector fijo: con la misma clave, el mismo resultado (el script de alta del repo privado firma igual). */
    static final String VECTOR = "v1.barberia-centro.ES.1762000000.AAAAAAAAAAA.yVdZVY4UpD997HHMYeX-HM0ES1gu_tvO0U5Qc6ZfWcg";

    private final Invitations invitations = new Invitations(KEY);

    @Test
    void firmaComoElScriptConLaMismaClave() {
        String token = invitations.create(new BusinessId("barberia-centro"), "ES", Instant.ofEpochSecond(1_762_000_000L), "AAAAAAAAAAA");

        assertThat(token).isEqualTo(VECTOR);
        assertThat(invitations.parse(token)).contains(new Invitation(new BusinessId("barberia-centro"), "ES",
                Instant.ofEpochSecond(1_762_000_000L), "AAAAAAAAAAA"));
    }

    @Test
    void unaInvitacionNuevaValeYLlevaUnNonceDistintoCadaVez() {
        Instant expires = Instant.parse("2026-11-03T10:00:00Z");

        String first = invitations.create(new BusinessId("estudio-nora"), "ES", expires);
        String second = invitations.create(new BusinessId("estudio-nora"), "ES", expires);

        assertThat(first).isNotEqualTo(second);
        Invitation parsed = invitations.parse(first).orElseThrow();
        assertThat(parsed.business()).isEqualTo(new BusinessId("estudio-nora"));
        assertThat(parsed.country()).isEqualTo("ES");
        assertThat(parsed.expiresAt()).isEqualTo(expires);
        assertThat(parsed.expired(expires.minusSeconds(1))).isFalse();
        assertThat(parsed.expired(expires)).isTrue();
        assertThat(parsed.usageKey()).startsWith("signup:estudio-nora:");
    }

    @Test
    void rechazaLaFirmaDeOtraClaveYCualquierCambio() {
        assertThat(new Invitations(key(8)).parse(VECTOR)).isEmpty();
        assertThat(invitations.parse(VECTOR.replace("barberia-centro", "barberia-centr"))).isEmpty();
        assertThat(invitations.parse(VECTOR.replace(".ES.", ".MX."))).isEmpty();
        assertThat(invitations.parse(VECTOR.replace("1762000000", "1792000000"))).isEmpty();
        // Un carácter de en medio de la firma (el último solo aporta bits de relleno).
        assertThat(invitations.parse(VECTOR.substring(0, VECTOR.length() - 20) + "Z" + VECTOR.substring(VECTOR.length() - 19))).isEmpty();
        assertThat(invitations.parse("v2" + VECTOR.substring(2))).isEmpty();
        assertThat(invitations.parse("")).isEmpty();
        assertThat(invitations.parse(null)).isEmpty();
        assertThat(invitations.parse("cualquier cosa")).isEmpty();
    }

    @Test
    void laClaveTieneQueTener32BytesOMas() {
        assertThatThrownBy(() -> new Invitations(new byte[16])).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Invitations(null)).isInstanceOf(IllegalArgumentException.class);
    }

    private static byte[] key(int seed) {
        byte[] key = new byte[32];
        Arrays.fill(key, (byte) seed);
        return key;
    }
}
