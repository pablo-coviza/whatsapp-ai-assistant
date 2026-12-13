package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

/**
 * La tabla del idioma en que se contesta (12/12/2026): lo que es inglés, lo que es castellano o valenciano y lo que no
 * dice nada. Lo que más importa es la segunda lista: un mensaje de aquí nunca puede salir como inglés.
 */
class ReplyLanguageTest {

    private static final List<String> ENGLISH = List.of(
            "Hi",
            "Hello!",
            "Hi, how much is a haircut?",
            "Do you have anything free tomorrow morning?",
            "What are your opening hours?",
            "Can I pay by card?",
            "PERSON",
            "I want to talk to a person",
            "I'm pregnant, can I still get the treatment?",
            "Where are you?",
            "Thanks!",
            "Yes please",
            "is this a bot",
            "How does the assistant work for a driving school?",
            "I have a barbershop in Dublin and I'd like to know the price",
            "can you call me");

    private static final List<String> SPANISH = List.of(
            "Hola",
            "Hola, ¿cuánto cuesta un corte?",
            "PERSONA no, gracias, solo quería el precio",
            "¿Tenéis hueco mañana por la tarde?",
            "Quiero una cita para el jueves a las 6",
            "Bon dia, quant costa un tall?",
            "Hi ha lloc demà?",
            "Hi han cites per a hui?",
            "Vull una cita per a dissabte",
            "Tot bé, gràcies",
            "Tengo una barbería en Valencia y quiero el asistente",
            "Buenas, quiero un pack premium",
            "Vale, gracias",
            "A las 10 am me va bien, ¿hay sitio?",
            "Me llamo Hannah y quiero una cita",
            "¿Se puede pagar con tarjeta o solo cash?");

    private static final List<String> SAYS_NOTHING = List.of(
            "",
            "   ",
            "ok",
            "OK!",
            "5",
            "17:30",
            "👍",
            "No",
            "PERSONA",
            "DEMO-barberia-norte",
            "Hello buenas",
            "¿Hacéis peeling?",
            "On esteu?",
            "Pablo");

    @Test
    void loQueEstaEnInglesSeContestaEnIngles() {
        SoftAssertions softly = new SoftAssertions();
        ENGLISH.forEach(text -> softly.assertThat(ReplyLanguage.detect(text)).as(text).contains(ReplyLanguage.EN));
        softly.assertAll();
    }

    @Test
    void elCastellanoYElValencianoNuncaSalenComoIngles() {
        SoftAssertions softly = new SoftAssertions();
        SPANISH.forEach(text -> softly.assertThat(ReplyLanguage.detect(text)).as(text).contains(ReplyLanguage.ES));
        softly.assertAll();
    }

    /** El valenciano se reconoce por palabras que solo son suyas: decide con qué idiomas se escucha una nota de voz. */
    @Test
    void elValencianoSeReconocePorSusPalabras() {
        SoftAssertions softly = new SoftAssertions();
        List.of("Bon dia, quant costa un tall de cabells?", "Vull una cita per a dissabte", "Hi ha lloc demà?",
                "Moltes gràcies!", "Obriu de vesprada?", "Teniu hora per a hui?")
                .forEach(text -> softly.assertThat(ReplyLanguage.valencian(text)).as(text).isTrue());
        List.of("Hola, ¿cuánto cuesta un corte de pelo?", "Quiero una cita para el sábado", "Muchas gracias",
                "Hi, how much is a haircut?", "Do you have anything free tomorrow?", "I'm quite tall, is that OK?",
                "How much per hour?", "ok", "", "   ")
                .forEach(text -> softly.assertThat(ReplyLanguage.valencian(text)).as("«" + text + "»").isFalse());
        softly.assertThat(ReplyLanguage.valencian(null)).isFalse();
        softly.assertAll();
    }

    @Test
    void conEmpateOSinPalabrasNoDiceNada() {
        SoftAssertions softly = new SoftAssertions();
        SAYS_NOTHING.forEach(text -> softly.assertThat(ReplyLanguage.detect(text)).as("«" + text + "»").isEmpty());
        softly.assertAll();
        assertThat(ReplyLanguage.detect(null)).isEmpty();
    }
}
