package com.pablocoviza.assistant.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** El asunto de cada aviso al operador y el negocio y el tipo que quedan en el log. */
class OperatorNoticeTest {

    private static final Business NORA = new Business(new BusinessId("estudio-nora"), "Estudio Nora", "1234567890",
            "instrucciones", "fallback");

    @Test
    void elAsuntoDelPresupuestoEsElDeSiempre() {
        assertThat(OperatorNotice.budget(NORA, "Lleva 24 €"))
                .isEqualTo(new OperatorNotice(NORA.id(), "presupuesto", "Presupuesto de Estudio Nora", "Lleva 24 €"));
    }

    @Test
    void cadaAvisoDeUnNegocioLlevaSuAsuntoConElNombreYSuTipo() {
        assertThat(OperatorNotice.agendaDown(NORA, "t"))
                .isEqualTo(new OperatorNotice(NORA.id(), "agenda_caida", "La agenda de Estudio Nora no responde", "t"));
        assertThat(OperatorNotice.numberDisconnected(NORA, "t")).isEqualTo(new OperatorNotice(NORA.id(),
                "numero_desconectado", "El WhatsApp de Estudio Nora se ha desconectado", "t"));
        assertThat(OperatorNotice.numberReconnected(NORA, "t")).isEqualTo(new OperatorNotice(NORA.id(),
                "numero_reconectado", "El WhatsApp de Estudio Nora se ha vuelto a conectar", "t"));
    }

    @Test
    void losAvisosSinNegocioNoLlevanId() {
        assertThat(OperatorNotice.webChatBudget("t"))
                .isEqualTo(new OperatorNotice(null, "tope_chat_web", "Tope del chat de la web", "t"));
        assertThat(OperatorNotice.accountUnmatched("t")).isEqualTo(
                new OperatorNotice(null, "cuenta_sin_negocio", "Un account_update de una cuenta sin negocio", "t"));
        assertThat(OperatorNotice.accountAmbiguous("t")).isEqualTo(new OperatorNotice(null, "cuenta_varios_negocios",
                "Un account_update de una cuenta con varios negocios", "t"));
    }

    /** El aviso de una demo abierta lleva el negocio virtual y el nombre del negocio interesado. */
    @Test
    void laDemoAbiertaLlevaElNegocioVirtualYElNombreDelNegocio() {
        Business lola = new Business(new BusinessId("demo-peluqueria-lola-k7q3x9"), "Peluquería Lola", "1234567892",
                "instrucciones", "fallback");

        assertThat(OperatorNotice.demoOpened(lola, "t")).isEqualTo(new OperatorNotice(
                new BusinessId("demo-peluqueria-lola-k7q3x9"), "demo_abierta", "Peluquería Lola ha abierto su demo", "t"));
    }

    @Test
    void laVentanaDelAltaSeIdentificaPorElIdDelNegocio() {
        assertThat(OperatorNotice.signupWindow(new BusinessId("barberia-centro"), "t")).isEqualTo(new OperatorNotice(
                new BusinessId("barberia-centro"), "ventana_alta", "La ventana de Meta del alta de barberia-centro ha fallado", "t"));
    }

    @Test
    void elTipoEsUnaPalabraSinEspaciosParaPoderFiltrarElLog() {
        assertThatThrownBy(() -> new OperatorNotice(null, "dos palabras", "asunto", "texto"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OperatorNotice(null, "Mayuscula", "asunto", "texto"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OperatorNotice(null, "tipo", null, "texto")).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new OperatorNotice(null, "tipo", "asunto", null)).isInstanceOf(NullPointerException.class);
    }
}
