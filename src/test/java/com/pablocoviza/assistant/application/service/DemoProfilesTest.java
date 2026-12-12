package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.pablocoviza.assistant.application.port.out.DemoProfileRepository;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.DemoProfile;
import com.pablocoviza.assistant.driven.memory.InMemoryDemoProfileRepository;
import com.pablocoviza.assistant.support.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** La caché de 60 s de los perfiles de demo, la última buena y el id sin perfil (docs/demo-por-contacto.md). */
class DemoProfilesTest {

    private static final String ID = "peluqueria-lola";
    /** assistant.demo.profile-ttl: un perfil vale 30 días desde que se sube. */
    private static final Duration PROFILE_TTL = Duration.ofDays(30);

    private final MutableClock clock = new MutableClock(Instant.parse("2026-10-29T10:00:00Z"), ZoneId.of("Europe/Madrid"));
    private final InMemoryDemoProfileRepository store = new InMemoryDemoProfileRepository();
    private final List<String> reads = new ArrayList<>();
    private RuntimeException readFailure;
    /** Cuenta las lecturas, y falla si se le pide. */
    private final DemoProfileRepository repository = new DemoProfileRepository() {
        @Override
        public Optional<DemoProfile> find(String id) {
            reads.add(id);
            if (readFailure != null) {
                throw readFailure;
            }
            return store.find(id);
        }

        @Override
        public void save(DemoProfile profile) {
            store.save(profile);
        }
    };
    private int parsed;
    /** Del perfil a su negocio: las instrucciones son el YAML; lo que contiene INVALID no valida. */
    private final DemoProfiles profiles = new DemoProfiles(repository, profile -> {
        parsed++;
        if (profile.yaml().contains("INVALID")) {
            throw new IllegalArgumentException("ficha rota: " + profile.yaml());
        }
        return new Business(profile.businessId(), "Peluquería Lola", "1234567892", profile.yaml(), "Fallback");
    }, PROFILE_TTL, clock);

    /** Un perfil subido ahora, como lo sube demo-prd.sh. */
    private DemoProfile uploadedNow(String id, long version, String yaml) {
        return new DemoProfile(id, version, yaml, clock.instant());
    }

    private final Logger logger = (Logger) LoggerFactory.getLogger(DemoProfiles.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    @BeforeEach
    void captureLog() {
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void releaseLog() {
        logger.detachAppender(appender);
    }

    private List<ILoggingEvent> warnings() {
        return appender.list.stream().filter(e -> e.getLevel() == Level.WARN).toList();
    }

    @Test
    void daElNegocioVirtualDelPerfilYLoRecuerda60Segundos() {
        store.save(uploadedNow(ID, 1, "Eres el asistente de Lola."));

        Optional<Business> first = profiles.business(ID);
        clock.advance(Duration.ofSeconds(59));
        Optional<Business> second = profiles.business(ID);

        assertThat(first).isPresent();
        assertThat(first.get().id().value()).isEqualTo("demo-peluqueria-lola");
        assertThat(first.get().instructions()).isEqualTo("Eres el asistente de Lola.");
        assertThat(second).as("la misma caché").containsSame(first.get());
        assertThat(reads).hasSize(1);
        assertThat(parsed).isEqualTo(1);
    }

    @Test
    void pasadoElMinutoLeeOtraVezYVeLaVersionNueva() {
        store.save(uploadedNow(ID, 1, "Versión uno."));
        profiles.business(ID);
        store.save(uploadedNow(ID, 2, "Versión dos."));

        clock.advance(Duration.ofSeconds(59));
        assertThat(profiles.business(ID).orElseThrow().instructions()).as("aún la caché").isEqualTo("Versión uno.");
        clock.advance(Duration.ofSeconds(1));
        assertThat(profiles.business(ID).orElseThrow().instructions()).isEqualTo("Versión dos.");

        assertThat(reads).hasSize(2);
        assertThat(warnings()).isEmpty();
    }

    @Test
    void siElPerfilNoCambiaNoVuelveAAnalizarlo() {
        store.save(uploadedNow(ID, 1, "Eres el asistente de Lola."));
        Business first = profiles.business(ID).orElseThrow();

        clock.advance(DemoProfiles.TTL.plusSeconds(1));
        Business second = profiles.business(ID).orElseThrow();

        assertThat(reads).hasSize(2);
        assertThat(parsed).isEqualTo(1);
        assertThat(second).isSameAs(first);
    }

    @Test
    void unIdSinPerfilEsVacioYTambienSeRecuerda60Segundos() {
        assertThat(profiles.business(ID)).isEmpty();
        store.save(uploadedNow(ID, 1, "Ya existe."));

        clock.advance(Duration.ofSeconds(59));
        assertThat(profiles.business(ID)).as("sigue vacío en la caché").isEmpty();
        assertThat(reads).hasSize(1);

        clock.advance(Duration.ofSeconds(1));
        assertThat(profiles.business(ID)).isPresent();
        assertThat(reads).hasSize(2);
    }

    @Test
    void unPerfilBorradoDejaDeDarNegocioCuandoCaducaLaCache() {
        store.save(uploadedNow(ID, 1, "Eres el asistente de Lola."));
        profiles.business(ID);
        store.delete(ID);

        assertThat(profiles.business(ID)).isPresent();
        clock.advance(DemoProfiles.TTL);
        assertThat(profiles.business(ID)).isEmpty();
    }

    // La caducidad (assistant.demo.profile-ttl, decidido por Pablo el 5/11/2026): a los 30 días de subirlo, como borrado.

    /** A los 30 días justos de subirlo deja de servirse, aunque esté en la caché: no espera a la lectura siguiente. */
    @Test
    void unPerfilDejaDeServirseALos30DiasDeSubirloAunqueEsteEnLaCache() {
        store.save(uploadedNow(ID, 1, "Eres el asistente de Lola."));
        profiles.business(ID);

        clock.advance(PROFILE_TTL.minusSeconds(1));
        assertThat(profiles.business(ID)).as("un segundo antes, sí").isPresent();
        clock.advance(Duration.ofSeconds(1));
        assertThat(profiles.business(ID)).as("en la caché de hace un segundo, ya no").isEmpty();
        clock.advance(DemoProfiles.TTL);
        assertThat(profiles.business(ID)).as("y leído otra vez, tampoco").isEmpty();

        assertThat(parsed).isEqualTo(1);
        assertThat(warnings()).isEmpty();
    }

    /** Caducado es lo mismo que borrado: ni se analiza ni avisa, y no ocupa el sitio de un perfil bueno. */
    @Test
    void unPerfilQueYaLlegaCaducadoNiSeAnalizaComoUnoBorrado() {
        store.save(new DemoProfile(ID, 1, "Eres el asistente de Lola.", clock.instant().minus(PROFILE_TTL)));

        assertThat(profiles.business(ID)).isEmpty();

        assertThat(parsed).isZero();
        assertThat(warnings()).isEmpty();
        assertThat(reads).hasSize(1);
        clock.advance(Duration.ofSeconds(59));
        assertThat(profiles.business(ID)).as("como un id sin perfil, se recuerda 60 s").isEmpty();
        assertThat(reads).hasSize(1);
    }

    /** Subirlo otra vez renueva la hora de la subida: vuelve a valer en un minuto como mucho, y otros 30 días. */
    @Test
    void subirloOtraVezLoRenuevaOtros30Dias() {
        store.save(uploadedNow(ID, 1, "Versión uno."));
        profiles.business(ID);
        clock.advance(PROFILE_TTL.plusDays(1));
        assertThat(profiles.business(ID)).isEmpty();

        store.save(uploadedNow(ID, 2, "Versión dos."));
        assertThat(profiles.business(ID)).as("aún la caché del minuto").isEmpty();
        clock.advance(DemoProfiles.TTL);
        assertThat(profiles.business(ID).orElseThrow().instructions()).isEqualTo("Versión dos.");

        clock.advance(PROFILE_TTL.minus(DemoProfiles.TTL).minusSeconds(1));
        assertThat(profiles.business(ID)).as("30 días desde la segunda subida, no desde la primera").isPresent();
        clock.advance(Duration.ofSeconds(1));
        assertThat(profiles.business(ID)).isEmpty();
    }

    /** Un perfil caducado no deja «última buena»: si lo que se sube después no valida, no vuelve la versión de antes. */
    @Test
    void unPerfilCaducadoNoDejaUltimaBuenaParaUnaVersionQueNoValida() {
        store.save(uploadedNow(ID, 1, "Versión buena."));
        profiles.business(ID);
        clock.advance(PROFILE_TTL);
        store.save(uploadedNow(ID, 2, "INVALID"));
        clock.advance(DemoProfiles.TTL);

        assertThat(profiles.business(ID)).isEmpty();
        assertThat(warnings()).singleElement().satisfies(warning -> assertThat(warning.getFormattedMessage()).contains(ID));
    }

    /** Con Firestore caído, la «última buena» sigue, pero solo hasta que caduca: tampoco entonces vale más de 30 días. */
    @Test
    void conFirestoreCaidoLaUltimaBuenaTambienCaduca() {
        store.save(uploadedNow(ID, 1, "Versión buena."));
        profiles.business(ID);
        clock.advance(PROFILE_TTL.minus(DemoProfiles.TTL));
        readFailure = new IllegalStateException("Firestore caído");

        assertThat(profiles.business(ID)).as("la última buena, con Firestore caído").isPresent();
        clock.advance(DemoProfiles.TTL);
        assertThat(profiles.business(ID)).isEmpty();
    }

    @Test
    void laCaducidadTieneQueSerPositiva() {
        for (Duration ttl : List.of(Duration.ZERO, Duration.ofDays(-1))) {
            assertThatThrownBy(() -> new DemoProfiles(repository, profile -> null, ttl, clock)).as(ttl.toString())
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void siLaVersionNuevaNoValidaSeQuedaConLaUltimaBuenaYLoApuntaSoloConIdYVersion() {
        store.save(uploadedNow(ID, 1, "Versión buena."));
        profiles.business(ID);
        store.save(uploadedNow(ID, 2, "INVALID con el texto secreto de la ficha"));

        clock.advance(DemoProfiles.TTL);
        Optional<Business> kept = profiles.business(ID);

        assertThat(kept).isPresent();
        assertThat(kept.get().instructions()).isEqualTo("Versión buena.");
        assertThat(warnings()).singleElement().satisfies(warning -> {
            assertThat(warning.getLevel()).isEqualTo(Level.WARN);
            assertThat(warning.getFormattedMessage()).contains(ID).contains("2").doesNotContain("secreto")
                    .doesNotContain("ficha rota");
            assertThat(warning.getThrowableProxy()).as("sin la excepción, que lleva trozos de la ficha").isNull();
        });
    }

    @Test
    void laVersionRotaSeApuntaUnaSolaVezAunqueSigaAhiMinutosDespues() {
        store.save(uploadedNow(ID, 1, "Versión buena."));
        profiles.business(ID);
        store.save(uploadedNow(ID, 2, "INVALID"));

        for (int minute = 0; minute < 5; minute++) {
            clock.advance(DemoProfiles.TTL);
            assertThat(profiles.business(ID).orElseThrow().instructions()).isEqualTo("Versión buena.");
        }

        assertThat(warnings()).hasSize(1);
        assertThat(parsed).as("la buena y la rota, una vez cada una").isEqualTo(2);
    }

    @Test
    void cuandoSeArreglaElPerfilEntraLaVersionNueva() {
        store.save(uploadedNow(ID, 1, "Versión buena."));
        profiles.business(ID);
        store.save(uploadedNow(ID, 2, "INVALID"));
        clock.advance(DemoProfiles.TTL);
        profiles.business(ID);

        store.save(uploadedNow(ID, 3, "Versión arreglada."));
        clock.advance(DemoProfiles.TTL);

        assertThat(profiles.business(ID).orElseThrow().instructions()).isEqualTo("Versión arreglada.");
        assertThat(warnings()).hasSize(1);
    }

    @Test
    void elMismoNumeroDeVersionConOtraFichaTambienSeLee() {
        store.save(uploadedNow(ID, 1, "Una ficha."));
        profiles.business(ID);
        store.save(uploadedNow(ID, 1, "Otra ficha, la misma versión."));

        clock.advance(DemoProfiles.TTL);

        assertThat(profiles.business(ID).orElseThrow().instructions()).isEqualTo("Otra ficha, la misma versión.");
    }

    @Test
    void sinNingunaVersionBuenaUnPerfilQueNoValidaEsComoSiNoExistiera() {
        store.save(uploadedNow(ID, 1, "INVALID"));

        assertThat(profiles.business(ID)).isEmpty();
        assertThat(warnings()).singleElement().satisfies(warning ->
                assertThat(warning.getFormattedMessage()).contains(ID).contains("1"));

        store.save(uploadedNow(ID, 2, "Ahora sí."));
        clock.advance(DemoProfiles.TTL);
        assertThat(profiles.business(ID)).isPresent();
    }

    /** Resiliencia: si Firestore falla, sigue la última buena; y sin ella no se reintenta en cada mensaje. */
    @Test
    void siFirestoreFallaSigueLaUltimaBuenaYSinEllaSeEspera() {
        store.save(uploadedNow(ID, 1, "Versión buena."));
        profiles.business(ID);
        readFailure = new IllegalStateException("Firestore caído: texto secreto");

        clock.advance(DemoProfiles.TTL);
        assertThat(profiles.business(ID).orElseThrow().instructions()).isEqualTo("Versión buena.");
        assertThat(profiles.business(ID)).isPresent();
        assertThat(reads).as("una lectura fallida y la caché del minuto").hasSize(2);

        assertThat(profiles.business("barberia-sur")).as("sin última buena, vacío").isEmpty();
        assertThat(profiles.business("barberia-sur")).isEmpty();
        assertThat(reads).as("el fallo se recuerda unos segundos").hasSize(3);
        clock.advance(DemoProfiles.FAILURE_TTL);
        readFailure = null;
        store.save(uploadedNow("barberia-sur", 1, "Ya está."));
        assertThat(profiles.business("barberia-sur")).isPresent();

        assertThat(warnings()).hasSize(2).allSatisfy(warning ->
                assertThat(warning.getFormattedMessage()).doesNotContain("secreto"));
        // El id de un perfil que no existe es lo que escribió quien mandó el código: no va al log.
        assertThat(warnings()).noneMatch(warning -> warning.getFormattedMessage().contains("barberia-sur"));
        assertThat(warnings().getFirst().getFormattedMessage()).contains(ID);
    }

    /** Los ids los elige quien escribe el código: la caché no crece sin límite. */
    @Test
    void laCacheTieneTopeAunqueSePidanMuchosIds() {
        for (int i = 0; i < DemoProfiles.MAX_ENTRIES * 3; i++) {
            assertThat(profiles.business("inventado-" + i)).isEmpty();
            clock.advance(Duration.ofSeconds(2)); // 30 ids por minuto: dentro del tope de lecturas
        }

        assertThat(profiles.cached()).isEqualTo(DemoProfiles.MAX_ENTRIES);
        assertThat(reads).as("cada id inventado se leyó una vez").hasSize(DemoProfiles.MAX_ENTRIES * 3);
    }

    /**
     * Cuotas por cliente: una ráfaga de ids inventados no vacía la caché ni expulsa al perfil de verdad. Lo comprueba
     * con Firestore caído: si el perfil se hubiera expulsado, no habría «última buena» que servir.
     */
    @Test
    void unaRafagaDeIdsInventadosNoExpulsaAlPerfilReal() {
        store.save(uploadedNow(ID, 1, "Versión buena."));
        profiles.business(ID);

        for (int i = 0; i < 300; i++) {
            profiles.business("inventado-" + i);
            clock.advance(Duration.ofSeconds(2)); // 30 ids por minuto: dentro del tope de lecturas
        }

        assertThat(profiles.cached()).isEqualTo(DemoProfiles.MAX_ENTRIES);
        readFailure = new IllegalStateException("Firestore caído");
        assertThat(profiles.business(ID)).as("la última buena, aunque su caché ya caducó").isPresent();
        assertThat(parsed).as("el perfil real no se ha vuelto a analizar").isEqualTo(1);
    }

    @Test
    void siLaCacheEstaLlenaUnIdSinPerfilExpulsaAOtroSinPerfilNuncaAUnPerfilBueno() {
        for (int i = 0; i < DemoProfiles.MAX_ENTRIES; i++) {
            store.save(uploadedNow("perfil-" + i, 1, "Ficha " + i));
            profiles.business("perfil-" + i);
            clock.advance(Duration.ofSeconds(1));
        }
        assertThat(profiles.cached()).isEqualTo(DemoProfiles.MAX_ENTRIES);

        assertThat(profiles.business("inventado")).as("no cabe y no se recuerda").isEmpty();
        assertThat(profiles.business("inventado")).isEmpty();

        assertThat(profiles.cached()).isEqualTo(DemoProfiles.MAX_ENTRIES);
        readFailure = new IllegalStateException("Firestore caído");
        assertThat(IntStream.range(0, DemoProfiles.MAX_ENTRIES).filter(i -> profiles.business("perfil-" + i).isPresent()))
                .as("ningún perfil bueno se ha perdido").hasSize(DemoProfiles.MAX_ENTRIES);
    }

    /** Un perfil bueno nuevo sí entra aunque la caché esté llena: expulsa primero a los ids sin perfil, y luego al más viejo. */
    @Test
    void unPerfilBuenoNuevoEntraConLaCacheLlenaExpulsandoPrimeroLosIdsSinPerfil() {
        store.save(uploadedNow(ID, 1, "Versión buena."));
        profiles.business(ID);
        for (int i = 0; i < DemoProfiles.MAX_ENTRIES - 1; i++) {
            profiles.business("inventado-" + i);
            clock.advance(Duration.ofSeconds(2)); // 30 ids por minuto: dentro del tope de lecturas
        }
        assertThat(profiles.cached()).isEqualTo(DemoProfiles.MAX_ENTRIES);
        store.save(uploadedNow("barberia-sur", 1, "Otra ficha."));

        assertThat(profiles.business("barberia-sur")).isPresent();

        assertThat(profiles.cached()).isEqualTo(DemoProfiles.MAX_ENTRIES);
        readFailure = new IllegalStateException("Firestore caído");
        assertThat(profiles.business(ID)).as("el perfil que ya estaba sigue").isPresent();
        assertThat(profiles.business("barberia-sur")).isPresent();
    }

    /** Las lecturas de ids sin perfil conocido tienen tope por minuto; los perfiles ya conocidos no cuentan. */
    @Test
    void lasLecturasDeIdsSinPerfilTienenTopePorMinutoYLosPerfilesConocidosSiguen() {
        store.save(uploadedNow(ID, 1, "Versión buena."));
        profiles.business(ID);
        clock.advance(DemoProfiles.TTL); // otro minuto: la ventana de lecturas empieza de cero y el perfil caduca
        reads.clear();

        for (int i = 0; i < 300; i++) {
            assertThat(profiles.business("inventado-" + i)).isEmpty();
        }

        assertThat(reads).as("solo las primeras del minuto llegan a la base").hasSize(DemoProfiles.MAX_UNKNOWN_LOOKUPS);
        assertThat(warnings()).as("y se avisa una vez, sin ningún id").singleElement().satisfies(warning ->
                assertThat(warning.getFormattedMessage()).doesNotContain("inventado"));
        assertThat(profiles.business(ID)).as("el perfil conocido, caducado, se vuelve a leer: no cuenta como id desconocido")
                .isPresent();
        assertThat(reads).hasSize(DemoProfiles.MAX_UNKNOWN_LOOKUPS + 1);

        clock.advance(DemoProfiles.TTL);
        store.save(uploadedNow("barberia-sur", 1, "Otra ficha."));
        assertThat(profiles.business("barberia-sur")).as("al minuto siguiente, un id nuevo ya se lee").isPresent();
    }
}
