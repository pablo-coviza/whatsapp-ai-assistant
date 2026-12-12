package com.pablocoviza.assistant.driving.panel;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/**
 * La página del panel en un móvil (21/11/2026: en el iPhone de Pablo las cajas de fecha y un enlace largo de una
 * consulta se salían de su tarjeta). Que cabe se comprueba con un navegador (docs/panel-negocio.md, sección 13); aquí
 * solo se vigila que las reglas que lo arreglan siguen en la página, para que no se pierdan en un cambio de estilos.
 */
class PanelPageMobileTest {

    private static String page() throws IOException {
        return new ClassPathResource("panel/panel.html").getContentAsString(StandardCharsets.UTF_8);
    }

    /** Safari del iPhone da a estas cajas un ancho propio: sin su aspecto nativo se portan como las demás. */
    @Test
    void lasCajasDeFechaYHoraNoLlevanElAnchoPropioDelIphone() throws IOException {
        String page = page();

        assertThat(page).contains("id=\"callado-hasta\" type=\"datetime-local\"", "id=\"bloqueo-desde\" type=\"datetime-local\"",
                "id=\"bloqueo-hasta\" type=\"datetime-local\"");
        assertThat(page).contains("input[type=\"datetime-local\"] { -webkit-appearance: none; appearance: none; display: block;"
                + " min-width: 0; max-width: 100%;");
        assertThat(page).contains(".fila > div { flex: 1 1 160px; min-width: 0; }");
    }

    /** Lo que escribe un cliente o el negocio puede llevar un enlace de cualquier largo: se parte, no ensancha la página. */
    @Test
    void unEnlaceLargoSeParteEnLaConsultaYEnLasRespuestasAprendidas() throws IOException {
        String page = page();

        assertThat(page).containsPattern("\\.consulta \\.pregunta \\{[^}]*white-space: pre-wrap; overflow-wrap: anywhere; }");
        assertThat(page).contains("table.textos { table-layout: fixed; }", "table.textos td { overflow-wrap: anywhere; }");
        assertThat(page).contains("var t = el('table', 'textos'); var h = el('tr');\n      ['Pregunta', 'Respuesta', '']");
    }

    /** Una lista que no quepa se mueve dentro de su caja, no la página entera. */
    @Test
    void lasListasSeMuevenDentroDeSuCaja() throws IOException {
        String page = page();

        assertThat(page).contains(".lista { overflow-x: auto; }");
        for (String id : new String[] {"citas", "bloqueos", "aprendidas", "excluidos"}) {
            assertThat(page).as(id).contains("<div id=\"" + id + "\" class=\"lista\"></div>");
        }
    }

    /** Todo el estilo va en el bloque con nonce: la CSP de la página no deja estilos en línea. */
    @Test
    void ningunEstiloVaEnLinea() throws IOException {
        assertThat(page()).doesNotContain(" style=\"").containsOnlyOnce("<style nonce=\"{{nonce}}\">");
    }
}
