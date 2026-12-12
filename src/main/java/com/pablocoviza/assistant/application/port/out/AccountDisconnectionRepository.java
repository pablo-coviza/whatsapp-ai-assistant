package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.model.AccountDisconnection;
import com.pablocoviza.assistant.domain.model.BusinessId;
import java.time.Instant;
import java.util.Optional;

/**
 * Los negocios cuyo número está desconectado de la plataforma (account_update de Meta, coexistencia): uno por negocio,
 * hasta que Meta avise de que se reconecta. Mientras haya uno, el asistente no contesta en ese número.
 *
 * <p>Meta puede reenviar un aviso tarde o desordenado (un PARTNER_REMOVED viejo después de la reconexión volvería a callar
 * el número). Por eso se guarda también la hora del último aviso procesado de cada negocio, aunque ya no haya
 * desconexión, y un aviso con una hora anterior a esa se ignora. La decisión es atómica en el almacén: dos instancias a
 * la vez no la cruzan.
 */
public interface AccountDisconnectionRepository {

    /** La desconexión de ahora; vacío si el número está conectado, aunque se recuerde la hora del último aviso. */
    Optional<AccountDisconnection> find(BusinessId business);

    /**
     * Anota la desconexión (disconnection.at() es la hora del aviso); si ya había una, manda la última. Si esa hora es
     * anterior a la del último aviso procesado del negocio no toca nada. Con la misma hora sí se anota: un reenvío del
     * mismo aviso lo deja igual.
     *
     * @return true si se ha anotado; false si era más vieja que el último aviso y se ha ignorado
     */
    boolean record(BusinessId business, AccountDisconnection disconnection);

    /**
     * El número se ha reconectado a la hora at: quita la desconexión y guarda at como la del último aviso procesado. Si
     * es anterior a la del último aviso procesado no toca nada. Reconectar un número que no estaba desconectado no es un
     * error.
     *
     * @return true si se ha aplicado; false si era más vieja que el último aviso y se ha ignorado
     */
    boolean reconnect(BusinessId business, Instant at);

    /** Olvida la desconexión y la hora del último aviso (el alta repetida del negocio). Quitar lo que no existe no es un error. */
    void clear(BusinessId business);
}
