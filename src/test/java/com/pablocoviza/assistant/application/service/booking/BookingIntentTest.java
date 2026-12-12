package com.pablocoviza.assistant.application.service.booking;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Lo que se entiende de una frase del cliente lo prueba BookingRequestParserTest. */
class BookingIntentTest {

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(delimiter = '|', textBlock = """
            ¡Hecho! Te he reservado el jueves a las 17:00.          | true
            Te hemos apuntado para mañana.                          | true
            Tu cita está confirmada para el sábado.                 | true
            Tu cita queda cancelada.                                | true
            Cita reservada: martes a las 10:30                      | true
            Listo, quedas apuntado a las cinco.                     | true
            Reservado para el viernes.                              | true
            El corte de caballero cuesta 15 €.                      | false
            Para pedir, cambiar o cancelar tu cita, escribe «cita». | false
            Abrimos de lunes a viernes de 10:00 a 14:00.            | false
            No veo la agenda: escribe «cita» y te salen los huecos.  | false
            ¡Listo! Lunes 26 de octubre, a las 17:00.                | true
            Te esperamos mañana a las 5.                             | true
            Dime día y hora: «barba el lunes a las 5».               | false
            Te esperamos en Calle Inventada, 1.                      | false
            """)
    void detectaLaIaQueAfirmaUnaCita(String aiText, boolean claims) {
        assertThat(BookingIntent.claimsBooking(aiText)).isEqualTo(claims);
    }
}
