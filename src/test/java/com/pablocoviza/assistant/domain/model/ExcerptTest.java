package com.pablocoviza.assistant.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** El extracto de una nota de voz para el correo al negocio (docs/voz/03-diseno.md, 3.12). */
class ExcerptTest {

    @Test
    void esElTextoDeLaNotaEnUnaSolaLinea() {
        assertThat(Excerpt.of("  Hola,\n quiero hablar\tcon   una persona.\r\n")).map(Excerpt::text)
                .contains("Hola, quiero hablar con una persona.");
    }

    @Test
    void seRecortaA300Caracteres() {
        String cut = Excerpt.of("palabra ".repeat(100)).orElseThrow().text();

        assertThat(cut).hasSize(300).endsWith("…").startsWith("palabra palabra");
        assertThat(Excerpt.of("a".repeat(300)).orElseThrow().text()).as("justo 300 entra entero").hasSize(300).doesNotContain("…");
    }

    /** Lo que parezca un enlace no llega al correo: el negocio no debe poder pulsar nada que haya dictado un cliente. */
    @Test
    void noLlevaEnlaces() {
        String text = Excerpt.of("Entra en https://malo.example/premio?x=1 o en www.malo.example y también banco-seguro.com/login"
                + " o escribe a ana@malo.example, gracias").orElseThrow().text();

        assertThat(text).doesNotContain("http", "www.", "malo.example", "banco-seguro.com", "@")
                .contains("Entra en", "[enlace quitado]", "gracias");
    }

    /** Tampoco en mayúsculas ni con una dirección de números: un programa de correo los enlaza igual. */
    @Test
    void noLlevaEnlacesEnMayusculasNiDireccionesDeNumeros() {
        String text = Excerpt.of("Entra en BANCO.COM/login o en Banco-Seguro.Com, o en MALO.EXAMPLE.ES, o en 203.0.113.7/premio"
                + " o en 203.0.113.7:8080, gracias").orElseThrow().text();

        assertThat(text).doesNotContain("BANCO", "Banco", "MALO", "203.0", "/login", "/premio", "8080")
                .contains("Entra en", "[enlace quitado]", "gracias");
    }

    @Test
    void lasHorasYLosPreciosNoSonEnlaces() {
        assertThat(Excerpt.of("¿Tenéis hueco a las 17.30? Me dijeron 12.50 euros. Vale.Gracias").map(Excerpt::text))
                .contains("¿Tenéis hueco a las 17.30? Me dijeron 12.50 euros. Vale.Gracias");
        assertThat(Excerpt.of("Somos 3.5 de media, el 1.2.3 no, y la versión 10.4.1 tampoco").map(Excerpt::text))
                .contains("Somos 3.5 de media, el 1.2.3 no, y la versión 10.4.1 tampoco");
    }

    @Test
    void sinTextoNoHayExtracto() {
        assertThat(Excerpt.of(null)).isEmpty();
        assertThat(Excerpt.of("  \n ")).isEmpty();
    }

    @Test
    void noSeImprime() {
        Excerpt excerpt = Excerpt.of("quiero hablar con una persona").orElseThrow();

        assertThat(excerpt.toString()).doesNotContain("persona").contains("29 caracteres");
        assertThat(new BusinessNotice.HandoffRequested(new ContactPseudonym("seudonimoContacto01"), HandoffReason.PERSONA,
                excerpt).toString()).as("ni dentro de un aviso").doesNotContain("hablar");
    }
}
