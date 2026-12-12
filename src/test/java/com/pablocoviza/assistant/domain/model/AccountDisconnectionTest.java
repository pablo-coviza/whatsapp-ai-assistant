package com.pablocoviza.assistant.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Lo que Meta avisa en un account_update y lo que se guarda de una desconexión. */
class AccountDisconnectionTest {

    private static final Instant AT = Instant.parse("2026-10-29T09:15:02Z");

    @Test
    void soloPartnerRemovedYAccountOffboardedSonUnaDesconexion() {
        assertThat(AccountKind.PARTNER_REMOVED.disconnects()).isTrue();
        assertThat(AccountKind.ACCOUNT_OFFBOARDED.disconnects()).isTrue();
        assertThat(AccountKind.ACCOUNT_RECONNECTED.disconnects()).isFalse();
        assertThat(AccountKind.OTRO.disconnects()).isFalse();

        assertThatThrownBy(() -> new AccountDisconnection(AccountKind.ACCOUNT_RECONNECTED, null, null, AT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AccountDisconnection(AccountKind.OTRO, null, null, AT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AccountDisconnection(null, null, null, AT)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new AccountDisconnection(AccountKind.PARTNER_REMOVED, null, null, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void elMotivoYElIniciadorPuedenFaltar() {
        assertThat(new AccountDisconnection(AccountKind.ACCOUNT_OFFBOARDED, null, null, AT).reason()).isNull();
    }

    @Test
    void elAvisoDeMetaNecesitaLaCuentaYElTipo() {
        assertThatThrownBy(() -> new AccountUpdate(null, AccountKind.OTRO, null, null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new AccountUpdate("100000000000999", null, null, null))
                .isInstanceOf(NullPointerException.class);
    }

    /** Cada motivo se explica en una frase, sin ids ni teléfonos, que vale para hablarle a Pablo y al negocio. */
    @Test
    void cadaMotivoTieneSuFraseSinDatos() {
        for (DisconnectReason reason : DisconnectReason.values()) {
            assertThat(reason.inWords()).as(reason.name()).isNotBlank().doesNotContainPattern("\\d");
        }
    }
}
