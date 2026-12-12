package com.pablocoviza.assistant.driven.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.AccountDisconnectionRepository;
import com.pablocoviza.assistant.domain.model.AccountDisconnection;
import com.pablocoviza.assistant.domain.model.AccountKind;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.DisconnectReason;
import com.pablocoviza.assistant.domain.model.Initiator;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Lo que cualquier implementación de AccountDisconnectionRepository tiene que cumplir (docs/coexistencia-pausa.md). */
public abstract class AccountDisconnectionRepositoryContract {

    private static final Instant T0 = Instant.parse("2026-10-29T09:15:02Z");

    private final BusinessId business = new BusinessId("negocio-" + UUID.randomUUID().toString().substring(0, 8));

    protected abstract AccountDisconnectionRepository repository();

    @Test
    void sinDesconexionNoHayNada() {
        assertThat(repository().find(business)).isEmpty();
    }

    @Test
    void guardaLaDesconexionConSuMotivoYQuienLaInicio() {
        AccountDisconnectionRepository repository = repository();
        AccountDisconnection disconnection = new AccountDisconnection(AccountKind.PARTNER_REMOVED,
                DisconnectReason.ACCOUNT_DISCONNECTED, Initiator.USER, T0);

        repository.record(business, disconnection);

        assertThat(repository.find(business)).contains(disconnection);
    }

    @Test
    void elMotivoYElIniciadorPuedenFaltar() {
        AccountDisconnectionRepository repository = repository();
        AccountDisconnection disconnection = new AccountDisconnection(AccountKind.ACCOUNT_OFFBOARDED, null, null, T0);

        repository.record(business, disconnection);

        assertThat(repository.find(business)).contains(disconnection);
    }

    @Test
    void laUltimaMandaYNoSeQuedaNadaDeLaAnterior() {
        AccountDisconnectionRepository repository = repository();
        repository.record(business, new AccountDisconnection(AccountKind.PARTNER_REMOVED,
                DisconnectReason.PRIMARY_INACTIVITY, Initiator.SYSTEM, T0));

        AccountDisconnection later = new AccountDisconnection(AccountKind.ACCOUNT_OFFBOARDED, null, null, T0.plusSeconds(3600));
        repository.record(business, later);

        assertThat(repository.find(business)).contains(later);
    }

    @Test
    void limpiarLaQuitaYQuitarLaQueNoExisteNoFalla() {
        AccountDisconnectionRepository repository = repository();
        repository.record(business, new AccountDisconnection(AccountKind.PARTNER_REMOVED, null, Initiator.USER, T0));

        repository.clear(business);
        assertThat(repository.find(business)).isEmpty();
        repository.clear(business);
        assertThat(repository.find(business)).isEmpty();
    }

    @Test
    void cadaNegocioTieneLaSuya() {
        AccountDisconnectionRepository repository = repository();
        BusinessId other = new BusinessId("otro-" + business.value());
        AccountDisconnection disconnection = new AccountDisconnection(AccountKind.PARTNER_REMOVED,
                DisconnectReason.CHANGE_NUMBER, Initiator.USER, T0);
        repository.record(business, disconnection);

        assertThat(repository.find(other)).isEmpty();

        repository.record(other, new AccountDisconnection(AccountKind.ACCOUNT_OFFBOARDED, null, null, T0));
        repository.clear(other);
        assertThat(repository.find(business)).contains(disconnection);
    }

    @Test
    void laHoraSeGuardaAlSegundo() {
        AccountDisconnectionRepository repository = repository();

        repository.record(business, new AccountDisconnection(AccountKind.PARTNER_REMOVED, null, null, T0.plusMillis(789)));

        assertThat(repository.find(business)).hasValueSatisfying(found -> assertThat(found.at()).isEqualTo(T0));
    }

    // El orden por la hora del aviso: Meta puede reenviar uno viejo después de uno más nuevo.

    @Test
    void unaDesconexionMasViejaQueLaAnotadaSeIgnoraYUnaIgualSeAnota() {
        AccountDisconnectionRepository repository = repository();
        AccountDisconnection current = new AccountDisconnection(AccountKind.PARTNER_REMOVED,
                DisconnectReason.ACCOUNT_DISCONNECTED, Initiator.USER, T0.plusSeconds(60));
        assertThat(repository.record(business, current)).isTrue();

        boolean older = repository.record(business, new AccountDisconnection(AccountKind.ACCOUNT_OFFBOARDED, null, null, T0));
        boolean repeated = repository.record(business, current);

        assertThat(older).as("más vieja que la anotada: se ignora").isFalse();
        assertThat(repeated).as("el mismo aviso reenviado: se anota igual").isTrue();
        assertThat(repository.find(business)).contains(current);
    }

    @Test
    void reconectarQuitaLaDesconexion() {
        AccountDisconnectionRepository repository = repository();
        repository.record(business, new AccountDisconnection(AccountKind.PARTNER_REMOVED, null, Initiator.USER, T0));

        assertThat(repository.reconnect(business, T0.plusSeconds(60))).isTrue();

        assertThat(repository.find(business)).isEmpty();
    }

    /** El caso del hallazgo: DESCONEXIÓN, RECONEXIÓN y la DESCONEXIÓN vieja reenviada: el número sigue conectado. */
    @Test
    void unaDesconexionViejaReenviadaTrasLaReconexionSeIgnora() {
        AccountDisconnectionRepository repository = repository();
        AccountDisconnection old = new AccountDisconnection(AccountKind.PARTNER_REMOVED, null, Initiator.USER, T0);
        repository.record(business, old);
        repository.reconnect(business, T0.plusSeconds(60));

        assertThat(repository.record(business, old)).isFalse();

        assertThat(repository.find(business)).isEmpty();
        AccountDisconnection later = new AccountDisconnection(AccountKind.PARTNER_REMOVED, null, null, T0.plusSeconds(120));
        assertThat(repository.record(business, later)).as("una desconexión nueva sí se anota").isTrue();
        assertThat(repository.find(business)).contains(later);
    }

    @Test
    void unaReconexionMasViejaQueLaDesconexionAnotadaNoLaQuita() {
        AccountDisconnectionRepository repository = repository();
        AccountDisconnection current = new AccountDisconnection(AccountKind.PARTNER_REMOVED, null, Initiator.USER, T0.plusSeconds(60));
        repository.record(business, current);

        assertThat(repository.reconnect(business, T0)).isFalse();

        assertThat(repository.find(business)).contains(current);
    }

    @Test
    void reconectarUnNumeroQueNoEstabaDesconectadoNoFallaYGuardaLaHora() {
        AccountDisconnectionRepository repository = repository();

        assertThat(repository.reconnect(business, T0.plusSeconds(60))).isTrue();
        assertThat(repository.reconnect(business, T0.plusSeconds(60))).as("el mismo aviso otra vez").isTrue();

        assertThat(repository.find(business)).isEmpty();
        assertThat(repository.record(business, new AccountDisconnection(AccountKind.PARTNER_REMOVED, null, null, T0)))
                .as("una desconexión anterior a la reconexión se ignora").isFalse();
        assertThat(repository.find(business)).isEmpty();
    }

    @Test
    void limpiarOlvidaTambienLaHoraDelUltimoAviso() {
        AccountDisconnectionRepository repository = repository();
        repository.reconnect(business, T0.plusSeconds(60));

        repository.clear(business);

        assertThat(repository.record(business, new AccountDisconnection(AccountKind.PARTNER_REMOVED, null, null, T0))).isTrue();
        assertThat(repository.find(business)).isPresent();
    }

    @Test
    void cadaNegocioOrdenaSusAvisosPorSuCuenta() {
        AccountDisconnectionRepository repository = repository();
        BusinessId other = new BusinessId("otro-" + business.value());
        repository.reconnect(business, T0.plusSeconds(60));

        assertThat(repository.record(other, new AccountDisconnection(AccountKind.PARTNER_REMOVED, null, null, T0))).isTrue();
        assertThat(repository.find(other)).isPresent();
        repository.clear(other);
    }
}
