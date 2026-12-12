package com.pablocoviza.assistant.driven.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.BusinessMonthlyUsage;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Lo que cualquier implementación de UsageRepository tiene que cumplir. */
public abstract class UsageRepositoryContract {

    private static final ContactPseudonym CONTACT = new ContactPseudonym("seudonimoContacto01");
    private static final LocalDate DAY = LocalDate.of(2026, 10, 15);
    private static final YearMonth MONTH = YearMonth.of(2026, 10);

    /** Cada test usa un negocio nuevo para no depender de lo que dejó otro. */
    private final BusinessId business = new BusinessId("negocio-" + UUID.randomUUID().toString().substring(0, 8));

    protected abstract UsageRepository repository();

    @Test
    void losMensajesDelContactoSeCuentanPorDia() {
        UsageRepository repository = repository();

        assertThat(repository.incrementContactMessages(business, CONTACT, DAY)).isEqualTo(1);
        assertThat(repository.incrementContactMessages(business, CONTACT, DAY)).isEqualTo(2);
        assertThat(repository.incrementContactMessages(business, CONTACT, DAY.plusDays(1))).isEqualTo(1);
        assertThat(repository.incrementContactMessages(business, new ContactPseudonym("seudonimoContacto02"), DAY)).isEqualTo(1);
    }

    @Test
    void lasRespuestasDelNegocioSeCuentanPorMes() {
        UsageRepository repository = repository();

        assertThat(repository.addBusinessUsage(business, MONTH, 1, BigDecimal.ZERO).replies()).isEqualTo(1);
        assertThat(repository.addBusinessUsage(business, MONTH, 1, BigDecimal.ZERO).replies()).isEqualTo(2);
        assertThat(repository.addBusinessUsage(business, MONTH.plusMonths(1), 1, BigDecimal.ZERO).replies()).isEqualTo(1);
    }

    @Test
    void elCosteDeIaSeAcumulaSinPerderPrecision() {
        UsageRepository repository = repository();

        assertThat(repository.businessUsage(business, MONTH).replies()).isZero();
        assertThat(repository.businessUsage(business, MONTH).aiCost()).isEqualByComparingTo("0");
        repository.addBusinessUsage(business, MONTH, 1, new BigDecimal("0.000585"));
        repository.addBusinessUsage(business, MONTH, 0, new BigDecimal("0.000585"));
        BusinessMonthlyUsage total = repository.addBusinessUsage(business, MONTH, 1, new BigDecimal("0.0166"));

        assertThat(total.replies()).isEqualTo(2);
        assertThat(total.aiCost()).isEqualByComparingTo("0.01777");
        assertThat(repository.businessUsage(business, MONTH).replies()).isEqualTo(2);
        assertThat(repository.businessUsage(business, MONTH).aiCost()).isEqualByComparingTo("0.01777");
    }

    @Test
    void losContadoresPorClaveSumanYSonIndependientes() {
        UsageRepository repository = repository();
        String key = "avisos-contacto:" + business.value() + ":2026-10-15T09:00";

        assertThat(repository.increment(key)).isEqualTo(1);
        assertThat(repository.increment(key)).isEqualTo(2);
        assertThat(repository.increment(key + "/otra")).as("la barra vale en la clave").isEqualTo(1);
        assertThat(repository.increment("panel-ip:" + business.value() + ":" + DAY)).isEqualTo(1);
    }

    @Test
    void losIncrementosPorClaveConcurrentesNoSePierden() throws Exception {
        UsageRepository repository = repository();
        String key = "avisos-contacto:" + business.value() + ":2026-10-15T10:00";

        List<Integer> values = runConcurrently(20, () -> repository.increment(key));

        assertThat(values).containsExactlyInAnyOrderElementsOf(IntStream.rangeClosed(1, 20).boxed().toList());
    }

    @Test
    void markOnceSoloDevuelveTrueLaPrimeraVez() {
        UsageRepository repository = repository();
        String key = "abuse:" + business.value() + ":34600000001:" + DAY;

        assertThat(repository.isMarked(key)).isFalse();
        assertThat(repository.isMarked(key)).as("mirar no marca").isFalse();
        assertThat(repository.markOnce(key)).isTrue();
        assertThat(repository.isMarked(key)).isTrue();
        assertThat(repository.markOnce(key)).isFalse();

        repository.unmark(key);
        assertThat(repository.isMarked(key)).as("sin marca al soltarla").isFalse();
        assertThat(repository.markOnce(key)).as("y se puede volver a marcar").isTrue();
        repository.unmark("nunca-marcada:" + business.value());
    }

    @Test
    void losIncrementosConcurrentesNoSePierdenNiSeRepiten() throws Exception {
        UsageRepository repository = repository();
        int calls = 25;

        List<Long> values = runConcurrently(calls,
                () -> repository.addBusinessUsage(business, MONTH, 1, BigDecimal.ZERO).replies());

        assertThat(values).containsExactlyInAnyOrderElementsOf(
                IntStream.rangeClosed(1, calls).mapToObj(Long::valueOf).toList());
    }

    @Test
    void elCosteConcurrenteSumaExacto() throws Exception {
        UsageRepository repository = repository();

        runConcurrently(20, () -> repository.addBusinessUsage(business, MONTH, 1, new BigDecimal("0.0166")));

        assertThat(repository.businessUsage(business, MONTH).replies()).isEqualTo(20);
        assertThat(repository.businessUsage(business, MONTH).aiCost()).isEqualByComparingTo("0.332");
    }

    // El total de las demos por contacto de un negocio base (docs/demo-por-contacto.md): lo miden el tope de las demos
    // juntas y las respuestas gratis de Meta del número.

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);
    private final BusinessId lola = new BusinessId("demo-lola-" + suffix);
    private final BusinessId sur = new BusinessId("demo-sur-" + suffix);

    @Test
    void loDeUnaDemoSeSumaAEllaYAlTotalDeLasDemosDeSuBase() {
        UsageRepository repository = repository();
        assertThat(repository.demosUsage(business, MONTH).replies()).isZero();
        assertThat(repository.demosUsage(business, MONTH).aiCost()).isEqualByComparingTo("0");

        BusinessMonthlyUsage first = repository.addDemoUsage(lola, business, MONTH, 1, new BigDecimal("0.000585"));
        repository.addDemoUsage(sur, business, MONTH, 2, new BigDecimal("0.5"));
        BusinessMonthlyUsage lolaTotal = repository.addDemoUsage(lola, business, MONTH, 1, new BigDecimal("0.0166"));

        assertThat(first.replies()).as("devuelve el total de la demo").isEqualTo(1);
        assertThat(lolaTotal.replies()).isEqualTo(2);
        assertThat(lolaTotal.aiCost()).isEqualByComparingTo("0.017185");
        assertThat(repository.businessUsage(lola, MONTH).replies()).isEqualTo(2);
        assertThat(repository.businessUsage(sur, MONTH).replies()).isEqualTo(2);
        BusinessMonthlyUsage demos = repository.demosUsage(business, MONTH);
        assertThat(demos.replies()).isEqualTo(4);
        assertThat(demos.aiCost()).isEqualByComparingTo("0.517185");
    }

    /** El total es de ese base y ese mes, y no se mezcla con el mes del propio base ni con el de ningún negocio. */
    @Test
    void elTotalDeLasDemosEsDeSuBaseYSuMesYNoSeMezclaConElDelBase() {
        UsageRepository repository = repository();
        BusinessId otherBase = new BusinessId("otro-" + suffix);

        repository.addDemoUsage(lola, business, MONTH, 3, new BigDecimal("0.3"));
        repository.addBusinessUsage(business, MONTH, 5, new BigDecimal("0.5"));

        assertThat(repository.businessUsage(business, MONTH).replies()).as("el base no suma lo de sus demos").isEqualTo(5);
        assertThat(repository.demosUsage(business, MONTH).replies()).as("ni las demos lo del base").isEqualTo(3);
        assertThat(repository.demosUsage(business, MONTH.plusMonths(1)).replies()).isZero();
        assertThat(repository.demosUsage(otherBase, MONTH).replies()).isZero();
        assertThat(repository.businessUsage(new BusinessId(business.value() + "-demos"), MONTH).replies()).isZero();
    }

    @Test
    void losUsosConcurrentesDeVariasDemosNoSePierdenEnElTotal() throws Exception {
        UsageRepository repository = repository();
        int calls = 20;

        List<Long> lolaTotals = runConcurrently(calls, () -> {
            repository.addDemoUsage(sur, business, MONTH, 1, new BigDecimal("0.0166"));
            return repository.addDemoUsage(lola, business, MONTH, 1, new BigDecimal("0.0166")).replies();
        });

        assertThat(lolaTotals).containsExactlyInAnyOrderElementsOf(
                IntStream.rangeClosed(1, calls).mapToObj(Long::valueOf).toList());
        assertThat(repository.demosUsage(business, MONTH).replies()).isEqualTo(2L * calls);
        assertThat(repository.demosUsage(business, MONTH).aiCost()).isEqualByComparingTo("0.664");
    }

    @Test
    void markOnceConcurrenteSoloGanaUno() throws Exception {
        UsageRepository repository = repository();
        String key = "budget:" + business.value() + ":2026-10:100";

        List<Boolean> results = runConcurrently(20, () -> repository.markOnce(key));

        assertThat(results).filteredOn(Boolean::booleanValue).hasSize(1);
    }

    /** El coste de la voz va aparte del de la IA, en el mismo mes del negocio (docs/voz/03-diseno.md, 3.13). */
    @Test
    void elCosteDeLaVozSeGuardaAparteDelDeLaIa() {
        UsageRepository repository = repository();
        assertThat(repository.businessUsage(business, MONTH).voiceCost()).isEqualByComparingTo("0");
        repository.addBusinessUsage(business, MONTH, 2, new BigDecimal("0.5"));

        BusinessMonthlyUsage first = repository.addBusinessVoiceCost(business, MONTH, new BigDecimal("0.0036"));
        BusinessMonthlyUsage total = repository.addBusinessVoiceCost(business, MONTH, new BigDecimal("0.000240"));

        assertThat(first.voiceCost()).isEqualByComparingTo("0.0036");
        assertThat(total.voiceCost()).as("devuelve el total").isEqualByComparingTo("0.00384");
        assertThat(total.replies()).as("no toca las respuestas").isEqualTo(2);
        assertThat(total.aiCost()).as("ni el coste de la IA").isEqualByComparingTo("0.5");
        BusinessMonthlyUsage after = repository.addBusinessUsage(business, MONTH, 1, new BigDecimal("0.1"));
        assertThat(after.voiceCost()).as("y una respuesta no borra la voz").isEqualByComparingTo("0.00384");
        assertThat(repository.businessUsage(business, MONTH)).satisfies(read -> {
            assertThat(read.replies()).isEqualTo(3);
            assertThat(read.aiCost()).isEqualByComparingTo("0.6");
            assertThat(read.voiceCost()).isEqualByComparingTo("0.00384");
        });
        assertThat(repository.businessUsage(business, MONTH.plusMonths(1)).voiceCost()).isEqualByComparingTo("0");
    }

    @Test
    void elCosteDeLaVozDeUnaDemoSeSumaAEllaYAlTotalDeLasDemos() {
        UsageRepository repository = repository();
        repository.addDemoUsage(lola, business, MONTH, 1, new BigDecimal("0.01"));

        BusinessMonthlyUsage lolaTotal = repository.addDemoVoiceCost(lola, business, MONTH, new BigDecimal("0.004"));
        repository.addDemoVoiceCost(sur, business, MONTH, new BigDecimal("0.001"));

        assertThat(lolaTotal.voiceCost()).as("devuelve el total de la demo").isEqualByComparingTo("0.004");
        assertThat(lolaTotal.aiCost()).isEqualByComparingTo("0.01");
        assertThat(repository.demosUsage(business, MONTH).voiceCost()).isEqualByComparingTo("0.005");
        assertThat(repository.demosUsage(business, MONTH).aiCost()).isEqualByComparingTo("0.01");
        assertThat(repository.businessUsage(business, MONTH).voiceCost()).as("el base no lleva lo de sus demos")
                .isEqualByComparingTo("0");
    }

    @Test
    void elCosteDeLaVozConcurrenteSumaExacto() throws Exception {
        UsageRepository repository = repository();

        runConcurrently(20, () -> repository.addBusinessVoiceCost(business, MONTH, new BigDecimal("0.000267")));

        assertThat(repository.businessUsage(business, MONTH).voiceCost()).isEqualByComparingTo("0.00534");
    }

    /** Sumar una cantidad, también negativa, a un contador por clave: la reserva de segundos de audio de un contacto. */
    @Test
    void unContadorPorClaveSumaCantidadesTambienNegativas() {
        UsageRepository repository = repository();
        String key = "voz-contacto:" + business.value() + ":seudonimoContacto01:" + DAY;

        assertThat(repository.add(key, 60)).isEqualTo(60);
        assertThat(repository.add(key, 60)).isEqualTo(120);
        assertThat(repository.add(key, -45)).as("el ajuste a lo que duró").isEqualTo(75);
        assertThat(repository.add(key, 0)).as("sumar cero lee el total").isEqualTo(75);
        assertThat(repository.add(key + "-otra", 1)).isEqualTo(1);
    }

    /** Veinte reservas a la vez: cada una ve un total distinto, así que el tope no se cuela. */
    @Test
    void lasSumasConcurrentesAUnContadorNoSePierden() throws Exception {
        UsageRepository repository = repository();
        String key = "voz-contacto:" + business.value() + ":seudonimoContacto02:" + DAY;

        List<Long> totals = runConcurrently(20, () -> repository.add(key, 60));

        assertThat(totals).containsExactlyInAnyOrderElementsOf(IntStream.rangeClosed(1, 20).mapToObj(i -> i * 60L).toList());
    }

    /**
     * La marca con hora (la repregunta de una nota de voz, docs/voz/03-diseno.md, 3.8): se crea solo si no hay otra
     * vigente; si la hay, devuelve su hora sin tocarla.
     */
    @Test
    void laMarcaConHoraSeCreaSoloSiNoHayOtraVigente() {
        UsageRepository repository = repository();
        String key = "repregunta:" + business.value() + ":34600000001";
        Instant first = Instant.parse("2026-11-12T10:00:00Z");
        Instant later = first.plusSeconds(45);

        assertThat(repository.stampOnce(key, first, first.minusSeconds(600))).as("la primera la crea").isEmpty();
        assertThat(repository.stampOnce(key, later, later.minusSeconds(600))).as("la vigente no se toca").contains(first);
        assertThat(repository.stampOnce(key, later.plusSeconds(60), later.minusSeconds(540))).contains(first);

        Instant muchLater = first.plusSeconds(601);
        assertThat(repository.stampOnce(key, muchLater, muchLater.minusSeconds(600))).as("caducada: se crea otra").isEmpty();
        assertThat(repository.stampOnce(key, muchLater.plusSeconds(1), muchLater.minusSeconds(599))).contains(muchLater);

        repository.unmark(key);
        assertThat(repository.stampOnce(key, muchLater.plusSeconds(2), muchLater.minusSeconds(598)))
                .as("sin marca al soltarla").isEmpty();
    }

    /** Vale mientras sea posterior a staleBefore: justo en el límite (10 minutos exactos) ya no. */
    @Test
    void laMarcaConHoraCaducaJustoEnElLimite() {
        UsageRepository repository = repository();
        String key = "repregunta:" + business.value() + ":34600000003";
        Instant first = Instant.parse("2026-11-12T10:00:00Z");
        repository.stampOnce(key, first, first.minusSeconds(600));

        assertThat(repository.stampOnce(key, first.plusSeconds(599), first.minusSeconds(1))).contains(first);
        assertThat(repository.stampOnce(key, first.plusSeconds(600), first)).as("a los 10 minutos justos").isEmpty();
    }

    @Test
    void laMarcaConHoraConcurrenteSoloLaCreaUno() throws Exception {
        UsageRepository repository = repository();
        String key = "repregunta:" + business.value() + ":34600000002";
        Instant now = Instant.parse("2026-11-12T10:00:00Z");

        List<Optional<Instant>> results = runConcurrently(20, () -> repository.stampOnce(key, now, now.minusSeconds(600)));

        assertThat(results).filteredOn(Optional::isEmpty).hasSize(1);
        assertThat(results).filteredOn(Optional::isPresent).allMatch(found -> found.get().equals(now));
    }

    protected static <T> List<T> runConcurrently(int calls, Callable<T> task) throws Exception {
        try (ExecutorService executor = Executors.newFixedThreadPool(8)) {
            List<Future<T>> futures = IntStream.range(0, calls).mapToObj(i -> executor.submit(task)).toList();
            List<T> results = new java.util.ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get());
            }
            return results;
        }
    }
}
