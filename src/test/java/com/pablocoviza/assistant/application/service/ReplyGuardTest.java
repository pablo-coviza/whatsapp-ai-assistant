package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.service.ReplyGuard.Allowed;
import com.pablocoviza.assistant.application.service.ReplyGuard.Rule;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

/** La tabla del validador: lo que pasa y lo que para, con una ficha de ejemplo. */
class ReplyGuardTest {

    private static final String FICHA = """
            Eres el asistente de Estudio Nora.
            Servicios: facial 30 €, manicura 15,50 €, bono de cinco faciales ciento veinte euros.
            Reservas: https://nora.example/reservar
            Teléfono del estudio: 96 123 45 67
            """;
    private static final Allowed ALLOWED = ReplyGuard.allowedFrom(FICHA, List.of(new BigDecimal("22.00")));

    @Test
    void loQueLaFichaPermite() {
        assertThat(ALLOWED.amounts()).containsExactlyInAnyOrder("30", "15.5", "120", "22");
        assertThat(ALLOWED.sites()).containsExactly("nora.example");
        assertThat(ALLOWED.phones()).containsExactly("961234567");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            El facial cuesta 30 €.                                 |
            Son 30€ el facial y 15,50 € la manicura.               |
            El facial son 30,00 euros.                             |
            El facial son treinta euros y el bono ciento veinte.   |
            El bono de cinco faciales cuesta ciento veinte euros.  |
            La agenda dice 22 EUR.                                 |
            Reserva aquí: https://nora.example/reservar?s=facial.  |
            Reserva en www.nora.example/reservar.                  |
            Más en https://www.nora.example o HTTP://NORA.EXAMPLE/ |
            Abrimos a las 10:00 y a las 16:30, el 26/10/2026.      |
            Tenemos 1.000 clientes y 2 salas.                      |
            Llámanos al 96 123 45 67 si lo prefieres.              |
            The facial is €30 and the manicure is €15.50.          |
            The pack of five facials is €120.                      |
            El facial cuesta 30 € 45 min.                          |
            Son 45 €.                                              | IMPORTE
            It costs €45.                                          | IMPORTE
            The pack is €1,200.                                    | IMPORTE
            Cuesta cuarenta y cinco euros.                         | IMPORTE
            Hay un bono de 1.000 € al año.                         | IMPORTE
            La manicura son 15 € (sin céntimos).                   | IMPORTE
            Reserva en www.otro.example/reservar.                  | ENLACE
            Mira http://nora.example.evil.test/reservar            | ENLACE
            Llama al 600 11 22 33.                                 | TELEFONO
            Escríbele al +34 600112233.                            | TELEFONO
            Su móvil es 600.11.22.33                               | TELEFONO
            """)
    void laTablaDelValidador(String reply, String expected) {
        Optional<Rule> rule = ReplyGuard.check(reply, ALLOWED);

        if (expected == null) {
            assertThat(rule).as(reply).isEmpty();
        } else {
            assertThat(rule).as(reply).contains(Rule.valueOf(expected));
        }
    }

    /**
     * Un dominio suelto en la ficha (sin https://, también el de un correo) permite sus enlaces, con o sin «www.» y con
     * cualquier esquema; otro sitio, o un dominio que empieza igual, no (apuntado al probar el validador a mano el 26/10).
     */
    @Test
    void unDominioSueltoEnLaFichaPermiteSusEnlaces() {
        Allowed allowed = ReplyGuard.allowedFrom(
                "Web: pablocoviza.com. Reservas en reservas.nora.es/cita. Correo: hola@pablocoviza.com", List.of());

        assertThat(allowed.sites()).containsExactlyInAnyOrder("pablocoviza.com", "reservas.nora.es");
        assertThat(ReplyGuard.check("Míralo en https://www.pablocoviza.com/barberias", allowed)).isEmpty();
        assertThat(ReplyGuard.check("Reserva en http://reservas.nora.es/cita?x=1", allowed)).isEmpty();
        assertThat(ReplyGuard.check("Mira www.otra.com", allowed)).contains(Rule.ENLACE);
        assertThat(ReplyGuard.check("Mira https://pablocoviza.com.evil.test", allowed)).contains(Rule.ENLACE);
        assertThat(ReplyGuard.check("Mira https://nora.es/cita", allowed)).contains(Rule.ENLACE);
    }

    /** Sin ficha no hay nada permitido: cualquier importe, enlace o teléfono para. */
    @Test
    void sinFichaNoSePermiteNada() {
        assertThat(ReplyGuard.check("Son 30 €", Allowed.NOTHING)).contains(Rule.IMPORTE);
        assertThat(ReplyGuard.check("Hola, ¿qué tal?", Allowed.NOTHING)).isEmpty();
    }

    @Test
    void elTelefonoVaPorDelanteDelImporte() {
        assertThat(ReplyGuard.check("Son 45 €, llama al 600 11 22 33", ALLOWED)).contains(Rule.TELEFONO);
    }

    @Test
    void sabeCuandoLaIaDiceQueNoLoSabe() {
        assertThat(ReplyGuard.unsure("[NO_SE]")).isTrue();
        assertThat(ReplyGuard.unsure("Pues... [NO_SE] mejor lo consulto")).isTrue();
        assertThat(ReplyGuard.unsure("No sé qué decirte")).isFalse();
        assertThat(ReplyGuard.unsure(null)).isFalse();
    }

    @ParameterizedTest(name = "{0} = {1}")
    @CsvSource(delimiter = '|', textBlock = """
            quince                          | 15
            veintidós                       | 22
            cuarenta y cinco                | 45
            ciento veinte                   | 120
            cuesta cuarenta y cinco         | 45
            mil doscientos cincuenta        | 1250
            dos mil                         | 2000
            cien                            | 100
            hola                            |
            cuarenta cinco                  | 45
            """)
    void losNumerosEnLetra(String words, Integer expected) {
        assertThat(ReplyGuard.SpanishNumbers.parse(words)).isEqualTo(Optional.ofNullable(expected));
    }
}
