package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.ExcludedContact;
import java.util.List;

/** Los contactos a los que el asistente no contesta, por negocio (docs/panel-negocio.md). Por seudónimo, nunca por número. */
public interface ExcludedContactRepository {

    boolean isExcluded(BusinessId business, ContactPseudonym contact);

    /** Por orden de exclusión. */
    List<ExcludedContact> list(BusinessId business);

    void exclude(BusinessId business, ExcludedContact contact);

    void readmit(BusinessId business, ContactPseudonym contact);
}
