package com.pablocoviza.assistant.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * El extracto de la nota de voz en los avisos al negocio (docs/voz/03-diseno.md, 3.12): en el cuerpo del traspaso y de
 * la consulta pendiente, nunca en el asunto y nunca en un tema de salud.
 */
class BusinessNoticeExcerptTest {

    private static final ContactPseudonym CONTACT = new ContactPseudonym("seudonimoContacto01");
    private static final Excerpt EXCERPT = Excerpt.of("Oye, que quiero hablar con alguien de la tienda").orElseThrow();
    private static final String NOTE = "Transcripción automática de una nota de voz. Puede tener errores.";

    @Test
    void elTraspasoLlevaElExtractoEnElCuerpoYNoEnElAsunto() {
        for (HandoffReason reason : new HandoffReason[] {HandoffReason.PERSONA, HandoffReason.QUEJA, HandoffReason.INSULTO}) {
            BusinessNotice notice = new BusinessNotice.HandoffRequested(CONTACT, reason, EXCERPT);

            assertThat(notice.ownerText()).as(reason.name())
                    .startsWith(new BusinessNotice.HandoffRequested(CONTACT, reason).ownerText())
                    .contains("«Oye, que quiero hablar con alguien de la tienda»").endsWith(NOTE);
            assertThat(notice.ownerSubject()).isEqualTo(new BusinessNotice.HandoffRequested(CONTACT, reason).ownerSubject())
                    .doesNotContain("tienda");
        }
    }

    @Test
    void laConsultaPendienteLlevaElExtractoEnElCuerpoYNoEnElAsunto() {
        BusinessNotice notice = new BusinessNotice.QuestionPending(CONTACT, EXCERPT);

        assertThat(notice.ownerText()).startsWith(new BusinessNotice.QuestionPending(CONTACT).ownerText())
                .contains("«Oye, que quiero hablar con alguien de la tienda»").endsWith(NOTE);
        assertThat(notice.ownerSubject()).doesNotContain("tienda");
    }

    /** En un tema de salud el aviso no lleva ningún detalle, tampoco si alguien le pasa un extracto (I10). */
    @Test
    void enUnTemaDeSaludElAvisoNuncaLlevaExtracto() {
        BusinessNotice.HandoffRequested notice = new BusinessNotice.HandoffRequested(CONTACT, HandoffReason.SALUD, EXCERPT);

        assertThat(notice.excerpt()).isNull();
        assertThat(notice.pseudonym()).isNull();
        assertThat(notice.ownerText()).isEqualTo(new BusinessNotice.HandoffRequested(null, HandoffReason.SALUD).ownerText())
                .doesNotContain("tienda", "nota de voz");
    }

    @Test
    void sinExtractoLosAvisosSonLosDeSiempre() {
        assertThat(new BusinessNotice.HandoffRequested(CONTACT, HandoffReason.PERSONA, null))
                .isEqualTo(new BusinessNotice.HandoffRequested(CONTACT, HandoffReason.PERSONA));
        assertThat(new BusinessNotice.QuestionPending(CONTACT).ownerText()).doesNotContain("nota de voz");
    }
}
