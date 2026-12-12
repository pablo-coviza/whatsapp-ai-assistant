package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.agenda.Proposal;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.time.Instant;
import java.util.Optional;

/**
 * Propuestas de cita: lo único que puede acabar en un efecto en la agenda. Se guarda solo el seudónimo
 * del contacto, nunca su teléfono. Los datos caducan solos (un día después de caducar la propuesta).
 */
public interface ProposalRepository {

    /** Guarda una propuesta nueva y la apunta como la última de su contacto. */
    void create(Proposal proposal);

    Optional<Proposal> find(String id);

    /** Id de la última propuesta del contacto, si queda. */
    Optional<String> latestFor(BusinessId business, ContactPseudonym contact);

    /**
     * La toma para ejecutarla, en una transacción. Se puede si está PROPOSED y sin caducar, o IN_PROGRESS con
     * el plazo vencido (la pulsación anterior se cortó: se repite con la misma clave). Si no, devuelve cómo
     * está, sin tocarla.
     */
    Claim claim(String id, Instant now, Instant leaseUntil);

    /** Cambia el estado solo si está en expected. Devuelve si lo cambió. */
    boolean transition(String id, Proposal.State expected, Proposal.State next);

    sealed interface Claim {
        /** La pulsación es la que ejecuta. */
        record Claimed(Proposal proposal) implements Claim {
        }

        /** Otra pulsación la está ejecutando o ya acabó, o caducó: no se ejecuta. */
        record NotClaimable(Proposal current) implements Claim {
        }

        record Missing() implements Claim {
        }
    }
}
