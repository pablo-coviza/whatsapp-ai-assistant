package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.driven.memory.InMemoryContactSaltRepository;
import com.pablocoviza.assistant.support.TestPrivacyKeys;
import org.junit.jupiter.api.Test;

class PseudonymizerTest {

    private static final BusinessId NORA = new BusinessId("estudio-nora");
    private static final BusinessId CENTRO = new BusinessId("barberia-centro");
    private static final ContactId LUCIA = new ContactId("34600000001");
    private static final ContactId MARTA = new ContactId("34600000002");

    private final InMemoryContactSaltRepository salts = new InMemoryContactSaltRepository();
    private final Pseudonymizer pseudonymizer = new Pseudonymizer(TestPrivacyKeys.keys(NORA, CENTRO), salts);

    @Test
    void elMismoContactoTieneElMismoSeudonimoEnSuNegocio() {
        assertThat(pseudonymizer.pseudonymOf(NORA, LUCIA)).isEqualTo(pseudonymizer.pseudonymOf(NORA, LUCIA));
        assertThat(pseudonymizer.pseudonymOf(NORA, LUCIA)).isNotEqualTo(pseudonymizer.pseudonymOf(NORA, MARTA));
    }

    @Test
    void cadaNegocioVeUnSeudonimoDistintoDelMismoContacto() {
        assertThat(pseudonymizer.pseudonymOf(NORA, LUCIA)).isNotEqualTo(pseudonymizer.pseudonymOf(CENTRO, LUCIA));
    }

    @Test
    void sinLaSalElSeudonimoYaNoSeEnlazaConLaPersona() {
        ContactPseudonym before = pseudonymizer.pseudonymOf(NORA, LUCIA);

        // Misma clave, sales borradas: es lo que deja la supresión del contacto.
        Pseudonymizer afterDeletion = new Pseudonymizer(TestPrivacyKeys.keys(NORA, CENTRO), new InMemoryContactSaltRepository());

        assertThat(afterDeletion.pseudonymOf(NORA, LUCIA)).isNotEqualTo(before);
    }

    @Test
    void elSeudonimoNoLlevaElTelefono() {
        String value = pseudonymizer.pseudonymOf(NORA, LUCIA).value();

        assertThat(value).doesNotContain("34600000001").doesNotContainPattern("\\d{9,}").hasSize(22);
    }

    @Test
    void laReferenciaDelMensajeLlevaLaVersionYNoElWamid() {
        String wamid = "wamid.HBgLMzQ2MDAwMDAwMDEVAgASGBQzQUM3RTk5";

        String ref = pseudonymizer.messageRef(wamid);

        assertThat(ref).startsWith("v1:").isEqualTo(pseudonymizer.messageRef(wamid))
                .doesNotContain("HBgL").doesNotContain("wamid");
        assertThat(pseudonymizer.messageRef(wamid + "x")).isNotEqualTo(ref);
    }

    /** El chat de la web: la conversación y la IP del día, por su seudónimo, siempre el mismo y sin el valor. */
    @Test
    void elSeudonimoDeLaWebEsEstableYNoLlevaElValor() {
        String conversation = "conversacion:0b5b8a1e-3c1f-4c55-9d7c-5a0f0e6f2a11";
        ContactPseudonym first = pseudonymizer.webPseudonymOf(conversation);

        assertThat(pseudonymizer.webPseudonymOf(conversation)).isEqualTo(first);
        assertThat(first.value()).hasSize(22).doesNotContain("0b5b8a1e");
        assertThat(pseudonymizer.webPseudonymOf("ip:2026-10-25:203.0.113.7"))
                .isNotEqualTo(pseudonymizer.webPseudonymOf("ip:2026-10-26:203.0.113.7"));
    }
}
