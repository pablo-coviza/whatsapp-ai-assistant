package com.pablocoviza.assistant.driven.firestore;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * La caducidad de infra/modulos/datos frente a las colecciones que escribe el código. Busca en
 * src/main/java los ficheros que escriben el campo "expireAt" y las colecciones que abren con
 * collection(...): las de esos ficheros deben tener política de caducidad, y las de los demás no.
 * Así, una colección nueva con expireAt sin política falla aquí, porque sus documentos se
 * quedarían para siempre (y los de processed_messages son datos personales seudonimizados); y si
 * contact_salts la tuviera, el seudónimo de cada contacto cambiaría al caducar su sal.
 *
 * <p>La regla va por fichero: un repositorio que mezclara una colección con expireAt y otra sin él
 * se clasificaría mal. Hoy cada repositorio es de un tipo.
 */
class FirestoreTtlInfraTest {

    private static final Path DATOS = Path.of("infra/modulos/datos/main.tf");
    private static final Path CODIGO = Path.of("src/main/java");
    private static final Pattern LISTA = Pattern.compile("colecciones_con_caducidad\\s*=\\s*\\[([^]]*)]");
    private static final Pattern NOMBRE = Pattern.compile("\"([a-z_]+)\"");
    private static final Pattern COLECCION = Pattern.compile("\\.collection\\(\\s*(?:\"([a-z_]+)\"|([A-Z_]+))\\s*\\)");
    private static final Pattern CONSTANTE = Pattern.compile("static final String ([A-Z_]+)\\s*=\\s*\"([a-z_]+)\"");

    @Test
    void caducanJustoLasColeccionesConExpireAt() throws IOException {
        Set<String> conExpireAt = new HashSet<>();
        Set<String> sinExpireAt = new HashSet<>();
        for (Path fichero : ficherosJava()) {
            String fuente = Files.readString(fichero);
            (fuente.contains("\"expireAt\"") ? conExpireAt : sinExpireAt).addAll(colecciones(fichero, fuente));
        }

        // Para que una expresión rota no pase en vacío: lo que hay hoy debe encontrarse.
        assertThat(conExpireAt).contains(
                FirestoreUsageRepository.CONTACT_DAILY,
                FirestoreUsageRepository.BUSINESS_MONTHLY,
                FirestoreUsageRepository.MARKS,
                FirestoreProcessedMessageRepository.PROCESSED_MESSAGES,
                FirestoreContactPauseRepository.CONTACT_PAUSES,
                FirestoreAgenda.APPOINTMENTS,
                FirestoreAgenda.DAYS,
                FirestoreProposalRepository.PROPOSALS,
                FirestoreProposalRepository.LATEST);
        assertThat(sinExpireAt).contains(FirestoreContactSaltRepository.CONTACT_SALTS);

        Set<String> conCaducidad = coleccionesConCaducidad();
        assertThat(conCaducidad).as("colecciones_con_caducidad en " + DATOS).isEqualTo(conExpireAt);
        assertThat(conCaducidad).doesNotContainAnyElementsOf(sinExpireAt);
    }

    private static List<Path> ficherosJava() throws IOException {
        try (Stream<Path> ficheros = Files.walk(CODIGO)) {
            return ficheros.filter(f -> f.toString().endsWith(".java")).toList();
        }
    }

    private static Set<String> colecciones(Path fichero, String fuente) {
        Map<String, String> constantes = new HashMap<>();
        Matcher constante = CONSTANTE.matcher(fuente);
        while (constante.find()) {
            constantes.put(constante.group(1), constante.group(2));
        }
        Set<String> colecciones = new HashSet<>();
        Matcher coleccion = COLECCION.matcher(fuente);
        while (coleccion.find()) {
            String nombre = coleccion.group(1) != null ? coleccion.group(1) : constantes.get(coleccion.group(2));
            assertThat(nombre).as("collection(" + coleccion.group(2) + ") en " + fichero + ": constante del mismo fichero")
                    .isNotNull();
            colecciones.add(nombre);
        }
        return colecciones;
    }

    private static Set<String> coleccionesConCaducidad() throws IOException {
        Matcher lista = LISTA.matcher(Files.readString(DATOS));
        assertThat(lista.find()).as("lista colecciones_con_caducidad en " + DATOS).isTrue();
        Set<String> conCaducidad = new HashSet<>();
        Matcher nombre = NOMBRE.matcher(lista.group(1));
        while (nombre.find()) {
            conCaducidad.add(nombre.group(1));
        }
        return conCaducidad;
    }
}
