package com.pablocoviza.assistant.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Un mensaje que es solo un enlace (visto el 20/11/2026: un reel compartido por error en la demo). */
class SharedLinkTest {

    @Test
    void unEnlaceSueltoOVariosSinNadaMasLoSon() {
        assertThat(SharedLink.isAll("https://www.facebook.com/reel/1234567890?mibextid=abc")).isTrue();
        assertThat(SharedLink.isAll("  HTTP://Ejemplo.example/a \n")).isTrue();
        assertThat(SharedLink.isAll("www.ejemplo.example")).isTrue();
        assertThat(SharedLink.isAll("https://a.example/1\nhttps://b.example/2")).isTrue();
    }

    @Test
    void conUnaPalabraMasYaEsUnMensaje() {
        assertThat(SharedLink.isAll("mira https://a.example/1")).isFalse();
        assertThat(SharedLink.isAll("https://a.example/1 ¿tenéis esto?")).isFalse();
        assertThat(SharedLink.isAll("¿A qué hora abrís?")).isFalse();
    }

    /** Solo lo que empieza como un enlace: una frase con un punto, un correo o un dominio a secas no lo son. */
    @Test
    void loQueNoEmpiezaComoUnEnlaceNoLoEs() {
        assertThat(SharedLink.isAll("Vale.Gracias")).isFalse();
        assertThat(SharedLink.isAll("ejemplo.example/reel")).isFalse();
        assertThat(SharedLink.isAll("alguien@ejemplo.example")).isFalse();
        assertThat(SharedLink.isAll("https://")).isFalse();
        assertThat(SharedLink.isAll("www.")).isFalse();
        assertThat(SharedLink.isAll("")).isFalse();
        assertThat(SharedLink.isAll("   ")).isFalse();
        assertThat(SharedLink.isAll(null)).isFalse();
    }

    /** Un mensaje largo hecho a mala idea se mira de una pasada. */
    @Test
    void unMensajeLargoDeEnlacesPegadosNoCuestaMasQueLeerlo() {
        String glued = "http://".repeat(20_000) + " x";

        long start = System.nanoTime();
        assertThat(SharedLink.isAll(glued)).isFalse();
        assertThat(System.nanoTime() - start).isLessThan(2_000_000_000L);
    }
}
