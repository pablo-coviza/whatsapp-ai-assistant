package com.pablocoviza.assistant.domain.agenda;

import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.util.Objects;

/**
 * El cliente para la agenda. pseudonym es el dueño de sus citas. phone lo necesitará una agenda real
 * (Booksy busca al cliente por su teléfono); la agenda de pruebas no lo guarda nunca.
 */
public record AgendaCustomer(ContactPseudonym pseudonym, ContactId phone) {

    public AgendaCustomer {
        Objects.requireNonNull(pseudonym, "pseudonym");
        Objects.requireNonNull(phone, "phone");
    }

    @Override
    public String toString() {
        return "AgendaCustomer[" + pseudonym + "]";
    }
}
