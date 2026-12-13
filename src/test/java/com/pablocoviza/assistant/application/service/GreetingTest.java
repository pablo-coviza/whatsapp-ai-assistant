package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** El saludo con que se contesta al que saluda y pide algo (docs/agenda-citas.md, 3.8). */
class GreetingTest {

    /** Cada saludo de la lista, seguido de una petición, con el saludo corto que se le contesta. */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            Hola, ¿tenéis hueco mañana a las 18:00?          | ¡Hola!
            hola ¿tenéis hueco mañana?                       | ¡Hola!
            Holaaa, quería cita                              | ¡Hola!
            Holi, ¿hay hora el lunes?                        | ¡Hola!
            Hey, ¿tenéis hueco hoy?                          | ¡Hola!
            Ey ¿abrís el sábado?                             | ¡Hola!
            Saludos, quería pedir cita                       | ¡Hola!
            Qué tal, ¿tenéis hueco mañana?                   | ¡Hola!
            ¿Qué tal? Quería cita para el jueves             | ¡Hola!
            Que tal estáis, quería cita                      | ¡Hola!
            Buenas, quería pedir cita                        | ¡Buenas!
            Buenos días, ¿tenéis hueco mañana?               | ¡Buenos días!
            Buenos dias ¿abrís hoy?                          | ¡Buenos días!
            Buen día, quería cita                            | ¡Buenos días!
            Buenas tardes, ¿tenéis hueco mañana?             | ¡Buenas tardes!
            Buenas noches, ¿hay hora mañana?                 | ¡Buenas noches!
            """)
    void cadaSaludoRecibeSuRespuestaCorta(String text, String reply) {
        assertThat(Greeting.replyTo(text)).contains(reply);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "¡Hola! ¿Tenéis hueco mañana?",
            "¡¡HOLA!! ¿TENÉIS HUECO MAÑANA?",
            "   hola,   tenéis hueco mañana",
            "...hola: quería cita",
            "👋 Hola, quería cita",
            "¡Hola!¿Tenéis hueco?",
            "HOLA\nQuería cita"})
    void conSignosMayusculasYEspaciosTambienSaluda(String text) {
        assertThat(Greeting.replyTo(text)).contains("¡Hola!");
    }

    @Test
    void conTildesYSinTildesEsLoMismo() {
        assertThat(Greeting.replyTo("BUENOS DÍAS, quería cita")).contains("¡Buenos días!");
        assertThat(Greeting.replyTo("buenos dias, queria cita")).contains("¡Buenos días!");
        assertThat(Greeting.replyTo("Qué tal, quería cita")).isEqualTo(Greeting.replyTo("que tal, queria cita"));
    }

    /** Con varios saludos seguidos, el primero; todos se quitan del principio. */
    @Test
    void conVariosSaludosContestaElPrimero() {
        assertThat(Greeting.replyTo("Hola, buenas tardes, quería cita")).contains("¡Hola!");
        assertThat(Greeting.replyTo("Buenas tardes, hola, quería cita")).contains("¡Buenas tardes!");
        assertThat(Greeting.replyTo("Hola, buenas")).as("solo saludos").isEmpty();
    }

    /** Un mensaje que es solo el saludo lo atiende la IA, que saluda y se presenta. */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"Hola", "hola!", "¡Hola!", "Hola 👋", "Buenas", "Buenos días", "Buenas tardes.", "Buenas noches",
            "Hey", "Ey!", "Holi", "Qué tal", "¿Qué tal?", "¿Qué tal estáis?", "Saludos", "Hola, buenas", "  "})
    void unMensajeQueEsSoloElSaludoNoEsEsteCaso(String text) {
        assertThat(Greeting.replyTo(text)).isEmpty();
    }

    /** Si el cliente no saluda al principio, no se le añade nada (un «hola» en medio del texto no saluda a nadie). */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "Quiero decir hola a Marc",
            "¿Tenéis hueco mañana? Hola de nuevo",
            "Quería cita. Buenas tardes",
            "Mañana por la mañana, buenos días a todos",
            "¿Tenéis hueco mañana a las 18:00 para corte y barba?",
            "Quiero cita",
            "¿Qué tal si me paso mañana a las 6?",
            "¿Qué tal el corte con degradado, cuánto cuesta?",
            "Holanda es bonita",
            "Eyeliner para mañana",
            "Heyward quería cita"})
    void sinSaludoAlPrincipioNoSeAnadeNada(String text) {
        assertThat(Greeting.replyTo(text)).isEmpty();
    }

    @ParameterizedTest
    @NullAndEmptySource
    void sinTextoNoHaySaludo(String text) {
        assertThat(Greeting.replyTo(text)).isEqualTo(Optional.empty());
    }

    /** Lo que queda tras los saludos del principio, para comparar palabras sueltas (HandoffDetector). */
    /** En inglés (12/12/2026): se saluda en inglés, y «hi ha» es valenciano. */
    @Test
    void enInglesSeSaludaEnIngles() {
        assertThat(Greeting.replyTo("Hi, do you have anything tomorrow?")).contains("Hi!");
        assertThat(Greeting.replyTo("Hello! How much is a haircut?")).contains("Hi!");
        assertThat(Greeting.replyTo("Good morning, I'd like an appointment")).contains("Good morning!");
        assertThat(Greeting.replyTo("Good afternoon. Are you open?")).contains("Good afternoon!");
        assertThat(Greeting.replyTo("Good evening, are you open?")).contains("Good evening!");
        assertThat(Greeting.replyTo("Hello")).as("solo el saludo").isEmpty();
        assertThat(Greeting.replyTo("Hi ha lloc demà?")).as("valenciano").isEmpty();
        assertThat(Greeting.replyTo("Hi han cites per a hui?")).as("valenciano").isEmpty();
        assertThat(Greeting.replyTo("Higiene facial, ¿cuánto cuesta?")).isEmpty();
        assertThat(Greeting.withoutGreeting("Hello, PERSON")).isEqualTo(", person");
    }

    @Test
    void sinElSaludoQuedaElResto() {
        assertThat(Greeting.withoutGreeting("Hola, PERSONA")).isEqualTo(", persona");
        assertThat(Greeting.withoutGreeting("¡Buenos días! Hola, quería cita")).isEqualTo(", queria cita");
        assertThat(Greeting.withoutGreeting("Quería cita, hola")).isEqualTo("queria cita, hola");
        assertThat(Greeting.withoutGreeting("Hola")).isEmpty();
        assertThat(Greeting.withoutGreeting(null)).isEmpty();
    }
}
