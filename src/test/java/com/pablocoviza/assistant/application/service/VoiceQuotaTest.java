package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.settings.DemoSettings;
import com.pablocoviza.assistant.application.settings.MetaRates;
import com.pablocoviza.assistant.application.settings.Pricing;
import com.pablocoviza.assistant.application.settings.QuotaLimits;
import com.pablocoviza.assistant.application.settings.VoiceSettings;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaCrossed;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaKind;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaUnit;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.BusinessMonthlyUsage;
import com.pablocoviza.assistant.domain.model.BusinessNotice;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.OperatorNotice;
import com.pablocoviza.assistant.driven.memory.InMemoryUsageRepository;
import com.pablocoviza.assistant.support.FakeTelemetry;
import com.pablocoviza.assistant.support.MutableClock;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Los topes y el coste de la voz (docs/voz/03-diseno.md, 3.13): el tope mensual de voz del negocio, los 10 minutos por
 * contacto y día con su reserva de 60 s, las 10 notas al día de una demo, y cuánto se suma al mes en cada caso.
 */
class VoiceQuotaTest {

    private static final Business NORA = new Business(new BusinessId("estudio-nora"), "Estudio Nora", "1",
            "Eres el asistente.", "Espera.");
    private static final BusinessId BASE = new BusinessId("barberia-norte");
    private static final Business LOLA = new Business(new BusinessId("demo-peluqueria-lola"), "Peluquería Lola", "2",
            "Eres el asistente.", "Espera.");
    private static final ContactPseudonym ANA = new ContactPseudonym("seudonimoContacto01");
    private static final ContactPseudonym LUIS = new ContactPseudonym("seudonimoContacto02");
    private static final YearMonth MONTH = YearMonth.of(2026, 11);

    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-12T10:00:00Z"), ZoneId.of("Europe/Madrid"));
    private final FailingUsage usage = new FailingUsage();
    private final FakeTelemetry telemetry = new FakeTelemetry();
    private final List<BusinessNotice> businessNotices = new ArrayList<>();
    private final List<OperatorNotice> operatorNotices = new ArrayList<>();
    private final CostCalculator costs = new CostCalculator(new Pricing(Map.of(), new BigDecimal("0.90"),
            Map.of("ES", new MetaRates(MetaRates.Currency.EUR, new BigDecimal("0.0166"), new BigDecimal("0.0166"),
                    new BigDecimal("0.0585"))), 1000));
    private final QuotaPolicy quotas = new QuotaPolicy(usage, new QuotaLimits(30, new BigDecimal("10"), 80, 200), costs,
            new DemoSettings(BASE, Duration.ofDays(7), "Saludo"));
    private final VoiceQuota quota = new VoiceQuota(VoiceSettings.Limits.DEFAULT, usage, quotas, costs,
            new BudgetNotices(usage, costs, (business, notice) -> businessNotices.add(notice), operatorNotices::add, telemetry),
            telemetry, clock);

    // El coste: segundos facturados por el precio, al mes del negocio y aparte del de la IA.

    @Test
    void unaNotaTranscritaSumaSuCosteAlMesYAjustaLaReservaALoQueDuro() {
        VoiceQuota.Reservation reservation = reserve(NORA, ANA);
        assertThat(quota.contactSeconds(NORA, ANA)).as("la reserva").isEqualTo(60);

        VoiceQuota.Charge charge = quota.settle(reservation, 15, Duration.ofMillis(14_200), 0);

        assertThat(charge.usdMicros()).isEqualByComparingTo("4000");
        assertThat(charge.notAdded()).isFalse();
        assertThat(usage.businessUsage(NORA.id(), MONTH).voiceCost()).isEqualByComparingTo("0.0036");
        assertThat(usage.businessUsage(NORA.id(), MONTH).aiCost()).isEqualByComparingTo("0");
        assertThat(quota.contactSeconds(NORA, ANA)).isEqualTo(15);
    }

    /** La duración la escribe quien manda el fichero y puede mentir a la baja: cuenta el mayor de los dos números. */
    @Test
    void laReservaSeAjustaAlMayorDeLosSegundosFacturadosYLaDuracionLeida() {
        quota.settle(reserve(NORA, ANA), 40, Duration.ofSeconds(5), 0);
        assertThat(quota.contactSeconds(NORA, ANA)).isEqualTo(40);

        quota.settle(reserve(NORA, ANA), 10, Duration.ofMillis(29_100), 0);
        assertThat(quota.contactSeconds(NORA, ANA)).as("40 más 30: la duración leída, hacia arriba").isEqualTo(70);
    }

    /** Si el audio no llegó a transcribirse (descarga fallida, demasiado largo, error claro), la reserva vuelve entera. */
    @Test
    void siNoSeTranscribeLaReservaSeDevuelveEnteraYNoCuestaNada() {
        quota.release(reserve(NORA, ANA));

        assertThat(quota.contactSeconds(NORA, ANA)).isZero();
        assertThat(usage.businessUsage(NORA.id(), MONTH).voiceCost()).isEqualByComparingTo("0");
    }

    /** Google no contestó a tiempo: puede haberlo cobrado. Se cuentan 60 s por intento y la reserva se queda. */
    @Test
    void unaTranscripcionSinRespuestaSeCuentaComoCobrada() {
        VoiceQuota.Charge charge = quota.settleUnanswered(reserve(NORA, ANA), 2);

        assertThat(charge.usdMicros()).as("120 s").isEqualByComparingTo("32000");
        assertThat(usage.businessUsage(NORA.id(), MONTH).voiceCost()).isEqualByComparingTo("0.0288");
        assertThat(quota.contactSeconds(NORA, ANA)).as("la reserva se queda en sus 60 s").isEqualTo(60);
    }

    /** Un intento sin respuesta se cuenta aunque el siguiente saliera bien. */
    @Test
    void unIntentoSinRespuestaSeCuentaAunqueElSiguienteSalgaBien() {
        VoiceQuota.Charge charge = quota.settle(reserve(NORA, ANA), 15, Duration.ofSeconds(15), 1);

        assertThat(charge.usdMicros()).as("15 s más los 60 s del intento sin respuesta").isEqualByComparingTo("20000");
        assertThat(quota.contactSeconds(NORA, ANA)).isEqualTo(15);
    }

    // El tope del contacto: 10 minutos al día, con reserva.

    @Test
    void elContactoTieneDiezMinutosDeAudioAlDia() {
        for (int i = 0; i < 10; i++) {
            quota.settle(reserve(NORA, ANA), 58, Duration.ofSeconds(58), 0);
        }
        assertThat(quota.contactSeconds(NORA, ANA)).isEqualTo(580);

        assertThat(quota.admit(NORA, ANA, false)).as("580 más la reserva de 60 pasan de 600")
                .isEqualTo(new VoiceQuota.Admission.Denied(VoiceQuota.Denial.TOPE_CONTACTO));
        assertThat(quota.contactSeconds(NORA, ANA)).as("la reserva que no cabe se devuelve").isEqualTo(580);
        assertThat(quota.admit(NORA, LUIS, false)).as("otro contacto no se entera").isInstanceOf(VoiceQuota.Admission.Reserved.class);

        clock.advance(Duration.ofDays(1));
        assertThat(quota.admit(NORA, ANA, false)).as("mañana vuelve a tener sus 10 minutos")
                .isInstanceOf(VoiceQuota.Admission.Reserved.class);
    }

    // El tope mensual de voz: se mira antes y se suma después.

    @Test
    void pasadoElTopeMensualDeVozNoSeAdmitenMasNotas() {
        usage.addBusinessVoiceCost(NORA.id(), MONTH, new BigDecimal("3"));

        assertThat(quota.admit(NORA, ANA, false)).isEqualTo(new VoiceQuota.Admission.Denied(VoiceQuota.Denial.TOPE_MES));
        assertThat(quota.contactSeconds(NORA, ANA)).as("sin reservar nada").isZero();

        clock.advance(Duration.ofDays(20));
        assertThat(quota.admit(NORA, ANA, false)).as("el día 1 vuelve").isInstanceOf(VoiceQuota.Admission.Reserved.class);
    }

    /** El coste de la IA no gasta el tope de voz: son 3 € de voz, no del presupuesto entero. */
    @Test
    void elTopeDeVozSoloCuentaLaVoz() {
        usage.addBusinessUsage(NORA.id(), MONTH, 100, new BigDecimal("9"));

        assertThat(quota.admit(NORA, ANA, false)).isInstanceOf(VoiceQuota.Admission.Reserved.class);
    }

    @Test
    void alOchentaPorCientoDelTopeDeVozAvisaAPabloUnaVez() {
        usage.addBusinessVoiceCost(NORA.id(), MONTH, new BigDecimal("2.399"));

        quota.settle(reserve(NORA, ANA), 15, Duration.ofSeconds(15), 0);
        quota.settle(reserve(NORA, ANA), 15, Duration.ofSeconds(15), 0);

        assertThat(operatorNotices).singleElement().satisfies(notice -> {
            assertThat(notice.business()).isEqualTo(NORA.id());
            assertThat(notice.text()).contains("voz", "3");
        });
        assertThat(businessNotices).isEmpty();
        assertThat(telemetry.of(QuotaCrossed.class)).singleElement().satisfies(crossed -> {
            assertThat(crossed.kind()).isEqualTo(QuotaKind.VOZ_80);
            assertThat(crossed.unit()).isEqualTo(QuotaUnit.EUR);
            assertThat(crossed.threshold()).isEqualByComparingTo("2.4");
            assertThat(crossed.contact()).isNull();
        });
    }

    @Test
    void alPasarElTopeDeVozAvisaAlNegocioYAPabloUnaVezYSeApagaLaVoz() {
        usage.addBusinessVoiceCost(NORA.id(), MONTH, new BigDecimal("2.999"));
        VoiceQuota.Reservation first = reserve(NORA, ANA);
        VoiceQuota.Reservation inFlight = reserve(NORA, LUIS);

        quota.settle(first, 15, Duration.ofSeconds(15), 0);
        quota.settle(inFlight, 15, Duration.ofSeconds(15), 0);

        assertThat(businessNotices).containsExactly(new BusinessNotice.VoiceBudgetCut());
        assertThat(operatorNotices).singleElement().extracting(OperatorNotice::text).asString().contains("voz", "día 1");
        assertThat(telemetry.of(QuotaCrossed.class)).extracting(QuotaCrossed::kind)
                .containsExactly(QuotaKind.VOZ_80, QuotaKind.VOZ_100);
        assertThat(usage.businessUsage(NORA.id(), MONTH).voiceCost()).as("solo se pasa por los audios en vuelo")
                .isEqualByComparingTo("3.0062");
        assertThat(quota.admit(NORA, ANA, false)).isEqualTo(new VoiceQuota.Admission.Denied(VoiceQuota.Denial.TOPE_MES));
    }

    // El almacén falla: al reservar se cierra; al ajustar, el cliente se atiende igual.

    @Test
    void siElAlmacenFallaAlReservarNoSeAdmite() {
        usage.failAdd = true;
        assertThat(quota.admit(NORA, ANA, false)).isEqualTo(new VoiceQuota.Admission.Denied(VoiceQuota.Denial.SIN_RESERVA));

        usage.failAdd = false;
        usage.failRead = true;
        assertThat(quota.admit(NORA, ANA, false)).as("tampoco si no se puede leer el tope del mes")
                .isEqualTo(new VoiceQuota.Admission.Denied(VoiceQuota.Denial.SIN_RESERVA));
    }

    @Test
    void siElAlmacenFallaAlAjustarElCosteQuedaMarcadoYLaReservaComoEstaba() {
        VoiceQuota.Reservation reservation = reserve(NORA, ANA);
        usage.failAdd = true;
        usage.failVoiceCost = true;

        VoiceQuota.Charge charge = quota.settle(reservation, 15, Duration.ofSeconds(15), 0);

        assertThat(charge.usdMicros()).isEqualByComparingTo("4000");
        assertThat(charge.notAdded()).as("el coste que no llegó a sumarse queda marcado").isTrue();
        usage.failAdd = false;
        assertThat(quota.contactSeconds(NORA, ANA)).as("cuenta de más, nunca de menos").isEqualTo(60);
    }

    /**
     * Si el coste no se pudo sumar al mes, el tope de voz no se queda ciego (revisión del 12/11/2026): esta instancia lo
     * sigue contando para admitir, y lo suma con el siguiente coste que sí entre.
     */
    @Test
    void elCosteQueNoSePudoSumarSigueContandoParaElTopeYSeSumaDespues() {
        usage.addBusinessVoiceCost(NORA.id(), MONTH, new BigDecimal("2.99"));
        VoiceQuota.Reservation first = reserve(NORA, ANA);
        VoiceQuota.Reservation second = reserve(NORA, LUIS);
        usage.failVoiceCost = true;

        VoiceQuota.Charge lost = quota.settle(first, 58, Duration.ofSeconds(58), 0);

        assertThat(lost.notAdded()).isTrue();
        assertThat(usage.businessUsage(NORA.id(), MONTH).voiceCost()).isEqualByComparingTo("2.99");
        assertThat(quota.admit(NORA, ANA, false)).as("2,99 más los 0,0139 pendientes pasan de 3 €")
                .isEqualTo(new VoiceQuota.Admission.Denied(VoiceQuota.Denial.TOPE_MES));

        usage.failVoiceCost = false;
        VoiceQuota.Charge next = quota.settle(second, 15, Duration.ofSeconds(15), 0);

        assertThat(next.notAdded()).isFalse();
        assertThat(usage.businessUsage(NORA.id(), MONTH).voiceCost()).as("lo pendiente entra con el siguiente")
                .isEqualByComparingTo("3.00752");
        assertThat(telemetry.of(QuotaCrossed.class)).extracting(QuotaCrossed::kind).contains(QuotaKind.VOZ_100);
    }

    /** Si el aviso no pudo salir al cruzar el tope, sale con la siguiente nota que se rechaza, y solo una vez. */
    @Test
    void siElAvisoDelTopeDeVozNoPudoSalirSeReintentaAlRechazarLaSiguienteNota() {
        usage.addBusinessVoiceCost(NORA.id(), MONTH, new BigDecimal("2.999"));
        VoiceQuota.Reservation reservation = reserve(NORA, ANA);
        usage.failMarks = true;
        quota.settle(reservation, 15, Duration.ofSeconds(15), 0);
        assertThat(businessNotices).isEmpty();
        usage.failMarks = false;

        quota.admit(NORA, ANA, false);
        quota.admit(NORA, LUIS, false);

        assertThat(businessNotices).containsExactly(new BusinessNotice.VoiceBudgetCut());
        assertThat(operatorNotices).hasSize(1);
        assertThat(telemetry.of(QuotaCrossed.class)).extracting(QuotaCrossed::kind).containsExactly(QuotaKind.VOZ_80, QuotaKind.VOZ_100);
    }

    /** Con el aviso al 100 %, el aviso previo y el del corte no comparten marca: el corte se avisa igual. */
    @Test
    void conElAvisoAlCienPorCienElCorteSeAvisaIgual() {
        VoiceSettings.Limits limits = new VoiceSettings.Limits(Duration.ofSeconds(58), Duration.ofSeconds(30),
                Duration.ofSeconds(12), 4, 1_500, new BigDecimal("3"), new BigDecimal("0.50"), 100, 600, 60, 10);
        VoiceQuota strict = new VoiceQuota(limits, usage, quotas, costs, new BudgetNotices(usage, costs,
                (business, notice) -> businessNotices.add(notice), operatorNotices::add, telemetry), telemetry, clock);
        usage.addBusinessVoiceCost(NORA.id(), MONTH, new BigDecimal("2.999"));

        strict.settle(((VoiceQuota.Admission.Reserved) strict.admit(NORA, ANA, false)).reservation(), 15,
                Duration.ofSeconds(15), 0);

        assertThat(businessNotices).containsExactly(new BusinessNotice.VoiceBudgetCut());
        assertThat(telemetry.of(QuotaCrossed.class)).extracting(QuotaCrossed::kind).contains(QuotaKind.VOZ_100);
    }

    /**
     * El tope del mes se vuelve a mirar con el turno ya cogido (stillOpen): así solo pueden pasarse las notas que ya se
     * están descargando o transcribiendo, no todas las que esperaban turno.
     */
    @Test
    void conElTurnoCogidoSeVuelveAMirarElTopeDelMes() {
        VoiceQuota.Reservation reservation = reserve(NORA, ANA);
        assertThat(quota.stillOpen(reservation)).isEmpty();

        usage.addBusinessVoiceCost(NORA.id(), MONTH, new BigDecimal("3"));
        assertThat(quota.stillOpen(reservation)).contains(VoiceQuota.Denial.TOPE_MES);

        usage.failRead = true;
        assertThat(quota.stillOpen(reservation)).as("si no se puede leer, se cierra").contains(VoiceQuota.Denial.SIN_RESERVA);
    }

    /** Un fallo al avisar no deja al cliente sin respuesta ni el coste sin sumar. */
    @Test
    void unFalloAlAvisarNoRompeElAjuste() {
        usage.addBusinessVoiceCost(NORA.id(), MONTH, new BigDecimal("2.999"));
        VoiceQuota.Reservation reservation = reserve(NORA, ANA);
        usage.failMarks = true;

        VoiceQuota.Charge charge = quota.settle(reservation, 15, Duration.ofSeconds(15), 0);

        assertThat(charge.notAdded()).isFalse();
        assertThat(usage.businessUsage(NORA.id(), MONTH).voiceCost()).isEqualByComparingTo("3.0026");
    }

    // Las demos: 10 notas por perfil y día, 0,50 € de voz al mes, y su voz cuenta en el total de las demos.

    @Test
    void unaDemoTieneDiezNotasAlDiaEntreTodosSusContactos() {
        for (int i = 0; i < 10; i++) {
            quota.settle(reserve(LOLA, new ContactPseudonym("seudonimoDeDemo%02d".formatted(i)), true), 10,
                    Duration.ofSeconds(10), 0);
        }

        assertThat(quota.admit(LOLA, ANA, true)).isEqualTo(new VoiceQuota.Admission.Denied(VoiceQuota.Denial.TOPE_DEMO));
        assertThat(quota.contactSeconds(LOLA, ANA)).as("la reserva del contacto se devuelve").isZero();
        assertThat(telemetry.of(QuotaCrossed.class)).singleElement().satisfies(crossed -> {
            assertThat(crossed.kind()).isEqualTo(QuotaKind.NOTAS_DEMO);
            assertThat(crossed.unit()).isEqualTo(QuotaUnit.NOTAS);
            assertThat(crossed.threshold()).isEqualByComparingTo("10");
        });
        quota.admit(LOLA, ANA, true);
        assertThat(telemetry.of(QuotaCrossed.class)).as("el evento, una vez al día").hasSize(1);

        clock.advance(Duration.ofDays(1));
        assertThat(quota.admit(LOLA, ANA, true)).isInstanceOf(VoiceQuota.Admission.Reserved.class);
    }

    /** Una nota de demo que no llega a transcribirse no gasta una de las diez. */
    @Test
    void unaNotaDeDemoQueNoSeTranscribeNoCuenta() {
        for (int i = 0; i < 12; i++) {
            quota.release(reserve(LOLA, ANA, true));
        }

        assertThat(quota.admit(LOLA, ANA, true)).isInstanceOf(VoiceQuota.Admission.Reserved.class);
    }

    @Test
    void laVozDeUnaDemoTieneSuTopeDelMesYCuentaEnElTotalDeLasDemos() {
        quota.settle(reserve(LOLA, ANA, true), 30, Duration.ofSeconds(30), 0);

        assertThat(usage.businessUsage(LOLA.id(), MONTH).voiceCost()).isEqualByComparingTo("0.0072");
        assertThat(usage.demosUsage(BASE, MONTH).voiceCost()).as("también en el total de las demos").isEqualByComparingTo("0.0072");

        usage.addDemoVoiceCost(LOLA.id(), BASE, MONTH, new BigDecimal("0.5"));
        assertThat(quota.admit(LOLA, ANA, true)).as("0,50 € de voz al mes por demo")
                .isEqualTo(new VoiceQuota.Admission.Denied(VoiceQuota.Denial.TOPE_MES));
        assertThat(quota.admit(NORA, ANA, false)).as("un negocio con 0,50 € sigue").isInstanceOf(VoiceQuota.Admission.Reserved.class);
    }

    /** Una demo no tiene negocio detrás: al pasar su tope de voz solo se entera Pablo. */
    @Test
    void alPasarElTopeDeVozDeUnaDemoSoloSeAvisaAPablo() {
        usage.addDemoVoiceCost(LOLA.id(), BASE, MONTH, new BigDecimal("0.499"));

        quota.settle(reserve(LOLA, ANA, true), 30, Duration.ofSeconds(30), 0);

        assertThat(businessNotices).isEmpty();
        assertThat(operatorNotices).hasSize(1);
        assertThat(telemetry.of(QuotaCrossed.class)).extracting(QuotaCrossed::kind).contains(QuotaKind.VOZ_100);
    }

    private VoiceQuota.Reservation reserve(Business business, ContactPseudonym contact) {
        return reserve(business, contact, false);
    }

    private VoiceQuota.Reservation reserve(Business business, ContactPseudonym contact, boolean demo) {
        return ((VoiceQuota.Admission.Reserved) quota.admit(business, contact, demo)).reservation();
    }

    /** El almacén en memoria, que falla donde el test le diga. */
    private static final class FailingUsage extends InMemoryUsageRepository {

        private boolean failAdd;
        private boolean failRead;
        private boolean failVoiceCost;
        private boolean failMarks;

        @Override
        public long add(String key, long delta) {
            if (failAdd) {
                throw new IllegalStateException("almacén caído");
            }
            return super.add(key, delta);
        }

        @Override
        public BusinessMonthlyUsage businessUsage(BusinessId business, YearMonth month) {
            if (failRead) {
                throw new IllegalStateException("almacén caído");
            }
            return super.businessUsage(business, month);
        }

        @Override
        public BusinessMonthlyUsage addBusinessVoiceCost(BusinessId business, YearMonth month, BigDecimal voiceCost) {
            if (failVoiceCost) {
                throw new IllegalStateException("almacén caído");
            }
            return super.addBusinessVoiceCost(business, month, voiceCost);
        }

        @Override
        public boolean markOnce(String key) {
            if (failMarks) {
                throw new IllegalStateException("almacén caído");
            }
            return super.markOnce(key);
        }
    }
}
