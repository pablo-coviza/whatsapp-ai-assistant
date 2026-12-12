package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.application.port.in.SignupUseCase.Check;
import com.pablocoviza.assistant.application.port.in.SignupUseCase.Outcome;
import com.pablocoviza.assistant.application.port.in.SignupUseCase.Problem;
import com.pablocoviza.assistant.application.port.out.GraphApiException;
import com.pablocoviza.assistant.application.port.out.MetaGraphApi;
import com.pablocoviza.assistant.application.port.out.OperatorNotifier;
import com.pablocoviza.assistant.application.port.out.SignupStore;
import com.pablocoviza.assistant.application.settings.SignupSettings;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Signup;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.SignupResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.SignupStep;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.BusinessToken;
import com.pablocoviza.assistant.domain.model.AccountDisconnection;
import com.pablocoviza.assistant.domain.model.AccountKind;
import com.pablocoviza.assistant.domain.model.DisconnectReason;
import com.pablocoviza.assistant.domain.model.Initiator;
import com.pablocoviza.assistant.driven.memory.InMemoryAccountDisconnectionRepository;
import com.pablocoviza.assistant.domain.model.OperatorNotice;
import com.pablocoviza.assistant.driven.memory.ConfiguredBusinessRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryUsageRepository;
import com.pablocoviza.assistant.support.FakeTelemetry;
import com.pablocoviza.assistant.support.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * El alta paso a paso (docs/arquitectura.md, 3.4): la WABA y el número salen del token, lo del navegador solo es
 * una pista (sin lista de Meta no vale ni eso), nada se guarda si algo falla, un número de otro negocio se rechaza y la
 * invitación solo se gasta cuando todo ha ido bien. Y si la ventana de Meta se cierra sin code, queda el evento y,
 * con código, un aviso a Pablo.
 */
class SignupServiceTest {

    private static final String APP_ID = "1000000000000001";
    private static final BusinessId CENTRO = new BusinessId("barberia-centro");
    private static final BusinessToken TOKEN = new BusinessToken("EAAtoken" + "x".repeat(60));

    private final MutableClock clock = new MutableClock(Instant.parse("2026-10-28T09:00:00Z"), ZoneId.of("Europe/Madrid"));
    private final Invitations invitations = new Invitations(key());
    private final InMemoryUsageRepository usage = new InMemoryUsageRepository();
    private final FakeTelemetry telemetry = new FakeTelemetry();
    private final FakeGraph graph = new FakeGraph();
    private final List<SignupStore.SignupRecord> saved = new ArrayList<>();
    /** Los negocios ya dados de alta, con su número: el alta no puede coger el de ninguno que no sea el suyo. */
    private final List<Business> existing = new ArrayList<>();
    private final List<OperatorNotice> notices = new ArrayList<>();
    private final InMemoryAccountDisconnectionRepository disconnections = new InMemoryAccountDisconnectionRepository();
    private OperatorNotifier notifier = notices::add;
    /** Cuántas llamadas a Meta llevaba el alta en cada guardado: el PIN se guarda antes de registrar. */
    private final List<Integer> callsAtSave = new ArrayList<>();
    private SignupStore store = record -> {
        saved.add(record);
        callsAtSave.add(graph.calls.size());
        return "projects/x/secrets/altas/versions/" + saved.size();
    };
    private final String invitation = invitations.create(CENTRO, "ES", clock.instant().plus(Duration.ofDays(7)));

    @Test
    void elAltaEnteraGuardaElTokenSuscribeLaAppRegistraElNumeroYGastaLaInvitacion() {
        Outcome outcome = service().complete(invitation, "AQBcode", "111", "222");

        assertThat(outcome).isEqualTo(new Outcome.Done(CENTRO, true, null));
        assertThat(graph.calls).containsExactly("exchange", "debug", "numbers 111", "subscribed? 111", "subscribe 111",
                "numero 222", "register 222");
        assertThat(graph.pin).matches("[0-9]{6}");
        // Dos versiones: el PIN antes de mandárselo a Meta (seis llamadas hechas, el registro aún no) y el resultado.
        assertThat(saved).hasSize(2);
        assertThat(callsAtSave).containsExactly(6, 7);
        assertThat(saved.getFirst()).satisfies(r -> {
            assertThat(r.pin()).isEqualTo(graph.pin);
            assertThat(r.registered()).isFalse();
            assertThat(r.registerErrorCode()).isNull();
            assertThat(r.onBusinessApp()).isFalse();
        });
        assertThat(saved.getLast()).satisfies(r -> {
            assertThat(r.business()).isEqualTo(CENTRO);
            assertThat(r.country()).isEqualTo("ES");
            assertThat(r.wabaId()).isEqualTo("111");
            assertThat(r.phoneNumberId()).isEqualTo("222");
            assertThat(r.token()).isEqualTo(TOKEN);
            assertThat(r.pin()).isEqualTo(graph.pin);
            assertThat(r.registered()).isTrue();
            assertThat(r.onBusinessApp()).isFalse();
            assertThat(r.at()).isEqualTo(clock.instant());
            assertThat(r.toString()).doesNotContain(TOKEN.value(), graph.pin);
        });
        assertThat(usage.isMarked("signup:barberia-centro:" + invitations.parse(invitation).orElseThrow().nonce())).isTrue();
        assertThat(telemetry.of(Signup.class)).singleElement().satisfies(e -> {
            assertThat(e.business()).isEqualTo(CENTRO);
            assertThat(e.step()).isEqualTo(SignupStep.CANJE);
            assertThat(e.result()).isEqualTo(SignupResult.OK);
            assertThat(e.registered()).isTrue();
        });
    }

    @Test
    void sinPistasDelNavegadorValeSiElTokenSoloLlegaAUnaCuentaConUnNumero() {
        assertThat(service().complete(invitation, "AQBcode", null, null)).isEqualTo(new Outcome.Done(CENTRO, true, null));
        assertThat(saved).last().extracting(SignupStore.SignupRecord::phoneNumberId).isEqualTo("222");
    }

    @Test
    void conVariasCuentasONumerosHaceFaltaLaPistaYTieneQueCuadrar() {
        graph.wabas = Set.of("111", "333");
        assertThat(service().complete(invitation, "AQBcode", null, null))
                .isEqualTo(new Outcome.Rejected(Problem.WABA_NO_CUADRA, null));
        assertThat(service().complete(invitation, "AQBcode", "999", null))
                .isEqualTo(new Outcome.Rejected(Problem.WABA_NO_CUADRA, null));
        assertThat(service().complete(invitation, "AQBcode", "333", "222")).isInstanceOf(Outcome.Done.class);

        saved.clear();
        String other = fresh();
        graph.wabas = Set.of("111");
        graph.numbers = List.of("222", "444");
        assertThat(service().complete(other, "AQBcode", "111", null))
                .isEqualTo(new Outcome.Rejected(Problem.NUMERO_NO_CUADRA, null));
        assertThat(service().complete(other, "AQBcode", "111", "555"))
                .isEqualTo(new Outcome.Rejected(Problem.NUMERO_NO_CUADRA, null));
        assertThat(saved).isEmpty();
    }

    /**
     * Si Meta no da la lista de WABA (granular_scopes vacío), la del navegador no vale: es lo que dice la página, no
     * Meta, y no se puede comprobar. No se da el alta y la invitación se puede repetir.
     */
    @Test
    void sinListaDeWabaEnElTokenSeRechazaAunqueElNavegadorDigaCual() {
        graph.wabas = Set.of();

        assertThat(service().complete(invitation, "AQBcode", "111", "222"))
                .isEqualTo(new Outcome.Rejected(Problem.WABA_NO_CUADRA, null));
        assertThat(service().complete(invitation, "AQBcode", null, "222"))
                .as("sin lista ni pista tampoco").isEqualTo(new Outcome.Rejected(Problem.WABA_NO_CUADRA, null));
        assertThat(saved).isEmpty();
        assertThat(graph.calls).doesNotContain("numbers 111", "subscribe 111", "register 222");
        assertThat(service().check(invitation).ok()).as("la invitación sigue valiendo").isTrue();
    }

    /** Lo mismo con los números: si Meta no da ninguno en la cuenta, no se coge el que diga la página. */
    @Test
    void sinListaDeNumerosEnLaCuentaSeRechazaAunqueElNavegadorDigaCual() {
        graph.numbers = List.of();

        assertThat(service().complete(invitation, "AQBcode", "111", "222"))
                .isEqualTo(new Outcome.Rejected(Problem.NUMERO_NO_CUADRA, null));
        assertThat(service().complete(invitation, "AQBcode", "111", null))
                .isEqualTo(new Outcome.Rejected(Problem.NUMERO_NO_CUADRA, null));
        assertThat(saved).isEmpty();
        assertThat(graph.calls).doesNotContain("subscribe 111", "register 222");
        assertThat(service().check(invitation).ok()).isTrue();
    }

    /**
     * El evento FINISH_ONLY_WABA de la página manda la cuenta y el número vacío: con un solo número en la cuenta, vale
     * el del token.
     */
    @Test
    void unNumeroEnBlancoValeSiLaCuentaSoloTieneUno() {
        assertThat(service().complete(invitation, "AQBcode", "111", "")).isEqualTo(new Outcome.Done(CENTRO, true, null));
        assertThat(saved).last().extracting(SignupStore.SignupRecord::phoneNumberId).isEqualTo("222");

        saved.clear();
        assertThat(service().complete(fresh(), "AQBcode", "111", "   ")).isEqualTo(new Outcome.Done(CENTRO, true, null));
        assertThat(saved).last().extracting(SignupStore.SignupRecord::phoneNumberId).isEqualTo("222");
    }

    /**
     * Un número que ya es de otro negocio no se da de alta: se pisarían los mensajes. No se toca nada en Meta, no se
     * guarda nada y la invitación no se gasta (se puede repetir con otro número).
     */
    @Test
    void unNumeroQueYaEsDeOtroNegocioSeRechazaSinGastarLaInvitacion() {
        existing.add(new Business(new BusinessId("estudio-nora"), "Estudio Nora", "222", "Eres el asistente.", "Te escribimos."));
        SignupService service = service();

        assertThat(service.complete(invitation, "AQBcode", "111", "222"))
                .isEqualTo(new Outcome.Rejected(Problem.NUMERO_DE_OTRO_NEGOCIO, null));

        assertThat(saved).isEmpty();
        assertThat(graph.calls).doesNotContain("subscribe 111", "subscribed? 111", "register 222", "numero 222");
        assertThat(usage.isMarked("signup:barberia-centro:" + invitations.parse(invitation).orElseThrow().nonce())).isFalse();
        assertThat(service.check(invitation).ok()).as("se puede repetir").isTrue();
        assertThat(telemetry.of(Signup.class).getFirst()).satisfies(e -> {
            assertThat(e.business()).isEqualTo(CENTRO);
            assertThat(e.step()).isEqualTo(SignupStep.CANJE);
            assertThat(e.result()).isEqualTo(SignupResult.NUMERO_DE_OTRO_NEGOCIO);
            assertThat(e.metaErrorCode()).isNull();
        });

        // Con la cuenta ya libre de ese número (o con otro), el mismo enlace vale.
        existing.clear();
        assertThat(service().complete(invitation, "AQBcode", "111", "222")).isEqualTo(new Outcome.Done(CENTRO, true, null));
    }

    /** Un negocio que repite su alta con su propio número no es «otro negocio». */
    @Test
    void elMismoNegocioPuedeVolverAHacerSuAltaConSuNumero() {
        existing.add(new Business(CENTRO, "Barbería Centro", "222", "Eres el asistente.", "Te escribimos."));

        assertThat(service().complete(invitation, "AQBcode", "111", "222")).isEqualTo(new Outcome.Done(CENTRO, true, null));
    }

    /**
     * La ventana de Meta se cerró con un error (el de Pablo del 29/10: #2655111 antes de dar ningún code): queda el evento
     * con el código y un aviso a Pablo, sin gastar la invitación.
     */
    @Test
    void laVentanaCerradaConCodigoDeMetaDejaElEventoYAvisaAPabloUnaVezAlDia() {
        SignupService service = service();

        assertThat(service.windowClosed(invitation, "PHONE_NUMBER_SETUP", 2655111)).isEqualTo(new Check(CENTRO, null));

        assertThat(telemetry.of(Signup.class)).singleElement().satisfies(e -> {
            assertThat(e.business()).isEqualTo(CENTRO);
            assertThat(e.step()).isEqualTo(SignupStep.VENTANA);
            assertThat(e.result()).isEqualTo(SignupResult.ERROR_META);
            assertThat(e.metaErrorCode()).isEqualTo(2655111);
            assertThat(e.latencyMs()).isZero();
        });
        assertThat(notices).singleElement().satisfies(n -> {
            assertThat(n.business()).isEqualTo(CENTRO);
            assertThat(n.kind()).isEqualTo("ventana_alta");
            assertThat(n.subject()).contains("barberia-centro");
            assertThat(n.text()).contains("barberia-centro", "2655111", "PHONE_NUMBER_SETUP");
        });
        assertThat(service.check(invitation).ok()).as("la invitación sigue sin gastar").isTrue();
        assertThat(graph.calls).as("sin tocar Meta").isEmpty();

        // El mismo día (UTC) el evento queda, pero el correo no se repite aunque haya cambiado el día en Madrid...
        clock.advance(Duration.ofHours(14).plusMinutes(30));
        service.windowClosed(invitation, null, 2655111);
        assertThat(telemetry.of(Signup.class).stream().filter(e -> e.step() == SignupStep.VENTANA)).hasSize(2);
        assertThat(notices).hasSize(1);

        // ...y al día siguiente, otra vez.
        clock.advance(Duration.ofHours(1));
        service.windowClosed(invitation, null, 2655111);
        assertThat(notices).hasSize(2);
        assertThat(notices.getLast().text()).contains("en el paso -");
    }

    /** Un aviso para cada negocio: la marca de «una vez al día» es por negocio. */
    @Test
    void elAvisoDelDiaEsPorNegocio() {
        BusinessId nora = new BusinessId("estudio-nora");

        service().windowClosed(invitation, null, 100);
        service().windowClosed(invitations.create(nora, "ES", clock.instant().plus(Duration.ofDays(7))), null, 100);

        assertThat(notices).extracting(OperatorNotice::business).containsExactly(CENTRO, nora);
    }

    /** Sin código de Meta es que el negocio cerró la ventana: solo el evento, que no es para despertar a Pablo. */
    @Test
    void laVentanaCerradaSinCodigoSoloDejaElEvento() {
        SignupService service = service();

        assertThat(service.windowClosed(invitation, "PHONE_NUMBER_SETUP", null)).isEqualTo(new Check(CENTRO, null));
        assertThat(service.windowClosed(invitation, null, null)).isEqualTo(new Check(CENTRO, null));

        assertThat(telemetry.of(Signup.class)).hasSize(2).allSatisfy(e -> {
            assertThat(e.business()).isEqualTo(CENTRO);
            assertThat(e.step()).isEqualTo(SignupStep.VENTANA);
            assertThat(e.result()).isEqualTo(SignupResult.CANCELADO);
            assertThat(e.metaErrorCode()).isNull();
        });
        assertThat(notices).isEmpty();
        assertThat(usage.isMarked("alta-ventana:barberia-centro:2026-10-28")).as("sin marca de aviso").isFalse();
    }

    /** Una invitación que no vale (falsa, caducada o ya usada) devuelve el problema y no deja ningún evento de ventana. */
    @Test
    void laVentanaCerradaConUnaInvitacionQueNoValeDevuelveElProblemaYNoDejaRastro() {
        SignupService service = service();
        String used = fresh();
        service.complete(used, "AQBcode", "111", "222");
        String expired = fresh();
        telemetry.clear();

        assertThat(service.windowClosed("v1.barberia-centro.ES.1.AAAAAAAAAAA.firmafalsa", "PHONE_NUMBER_SETUP", 100))
                .isEqualTo(new Check(null, Problem.INVITACION_INVALIDA));
        assertThat(service.windowClosed(null, null, 100)).isEqualTo(new Check(null, Problem.INVITACION_INVALIDA));
        assertThat(service.windowClosed(used, null, 100)).isEqualTo(new Check(null, Problem.INVITACION_USADA));
        clock.advance(Duration.ofDays(8));
        assertThat(service.windowClosed(expired, null, 100)).isEqualTo(new Check(null, Problem.INVITACION_CADUCADA));

        assertThat(telemetry.events()).isEmpty();
        assertThat(notices).isEmpty();
    }

    /** Lo que llega del navegador y no tiene la forma de un paso o de un código no entra ni en el evento ni en el aviso. */
    @Test
    void elPasoOElCodigoQueNoTienenFormaNoEntranEnElEventoNiEnElAviso() {
        SignupService service = service();

        service.windowClosed(invitation, "paso con <b>texto libre</b>", 100);
        assertThat(notices).singleElement().satisfies(n -> assertThat(n.text())
                .contains("con el código 100 en el paso -").doesNotContain("texto libre", "<b>"));

        service.windowClosed(invitation, "PASO", -1);
        service.windowClosed(invitation, "PASO", 100_000_000);
        assertThat(telemetry.of(Signup.class)).extracting(Signup::result)
                .containsExactly(SignupResult.ERROR_META, SignupResult.CANCELADO, SignupResult.CANCELADO);
        assertThat(telemetry.of(Signup.class)).extracting(Signup::metaErrorCode).containsExactly(100, null, null);
        assertThat(notices).hasSize(1);
    }

    /** Si el aviso a Pablo falla, la página no se entera: el evento ya está y la respuesta es la de siempre. */
    @Test
    void siElAvisoAPabloFallaLaVentanaCerradaSigueFuncionando() {
        notifier = notice -> {
            throw new IllegalStateException("correo caído");
        };

        assertThat(service().windowClosed(invitation, "PHONE_NUMBER_SETUP", 2655111)).isEqualTo(new Check(CENTRO, null));
        assertThat(telemetry.of(Signup.class)).singleElement().extracting(Signup::result).isEqualTo(SignupResult.ERROR_META);
    }

    private String fresh() {
        return invitations.create(CENTRO, "ES", clock.instant().plus(Duration.ofDays(7)));
    }

    @Test
    void siElNumeroNoSeRegistraElAltaSigueYSeApuntaElCodigo() {
        graph.registerError = 133016;

        Outcome outcome = service().complete(invitation, "AQBcode", "111", "222");

        assertThat(outcome).isEqualTo(new Outcome.Done(CENTRO, false, 133016));
        assertThat(saved).hasSize(2);
        assertThat(saved.getLast()).satisfies(r -> {
            assertThat(r.registered()).isFalse();
            assertThat(r.registerErrorCode()).isEqualTo(133016);
            assertThat(r.pin()).isEqualTo(graph.pin);
        });
        assertThat(telemetry.of(Signup.class).getFirst().metaErrorCode()).isEqualTo(133016);
    }

    /**
     * Un número que viene de la app WhatsApp Business (coexistencia) ya está registrado: la guía de Meta dice que ese
     * paso se salta, así que ni PIN ni registro.
     */
    @Test
    void unNumeroDeLaAppWhatsAppBusinessNoSeRegistraNiLlevaPin() {
        graph.onBusinessApp = true;

        Outcome outcome = service().complete(invitation, "AQBcode", "111", "222");

        assertThat(outcome).isEqualTo(new Outcome.Done(CENTRO, true, null));
        assertThat(graph.calls).contains("numero 222").doesNotContain("register 222");
        assertThat(graph.pin).isNull();
        assertThat(saved).singleElement().satisfies(r -> {
            assertThat(r.onBusinessApp()).isTrue();
            assertThat(r.registered()).isTrue();
            assertThat(r.registerErrorCode()).isNull();
            assertThat(r.pin()).isNull();
            assertThat(r.toString()).contains("de la app WhatsApp Business");
        });
        assertThat(telemetry.of(Signup.class).getFirst().registered()).isTrue();
    }

    /** Si no se puede saber si viene de la app, no se le manda ningún PIN: queda el código y se mira a mano. */
    @Test
    void siNoSeSabeSiVieneDeLaAppNoSeRegistraYSeApuntaElCodigo() {
        graph.phoneError = 190;

        Outcome outcome = service().complete(invitation, "AQBcode", "111", "222");

        assertThat(outcome).isEqualTo(new Outcome.Done(CENTRO, false, 190));
        assertThat(graph.calls).doesNotContain("register 222");
        assertThat(saved).singleElement().satisfies(r -> {
            assertThat(r.registered()).isFalse();
            assertThat(r.registerErrorCode()).isEqualTo(190);
            assertThat(r.onBusinessApp()).isFalse();
            assertThat(r.pin()).isNull();
        });
        assertThat(telemetry.of(Signup.class).getFirst().metaErrorCode()).isEqualTo(190);
    }

    @Test
    void siLaAppYaEstaSuscritaNoLaVuelveASuscribir() {
        graph.subscribed = true;

        service().complete(invitation, "AQBcode", "111", "222");

        assertThat(graph.calls).doesNotContain("subscribe 111");
    }

    @Test
    void unCodeCaducadoNoGastaLaInvitacionYSePuedeRepetir() {
        graph.exchangeError = 100;
        SignupService service = service();

        assertThat(service.complete(invitation, "AQBviejo", "111", "222"))
                .isEqualTo(new Outcome.Rejected(Problem.CANJE_FALLIDO, 100));
        assertThat(saved).isEmpty();
        assertThat(service.check(invitation).ok()).isTrue();

        graph.exchangeError = null;
        assertThat(service.complete(invitation, "AQBnuevo", "111", "222")).isInstanceOf(Outcome.Done.class);
    }

    @Test
    void unTokenQueNoValeDeOtraAppOSinPermisosSeRechaza() {
        graph.valid = false;
        assertThat(service().complete(invitation, "AQBcode", "111", "222"))
                .isEqualTo(new Outcome.Rejected(Problem.TOKEN_INVALIDO, null));

        graph.valid = true;
        graph.appId = "999";
        assertThat(service().complete(invitation, "AQBcode", "111", "222"))
                .isEqualTo(new Outcome.Rejected(Problem.TOKEN_DE_OTRA_APP, null));

        graph.appId = APP_ID;
        graph.scopes = Set.of("whatsapp_business_management");
        assertThat(service().complete(invitation, "AQBcode", "111", "222"))
                .isEqualTo(new Outcome.Rejected(Problem.SIN_PERMISOS, null));
        assertThat(saved).isEmpty();
        assertThat(graph.calls).doesNotContain("subscribe 111", "register 222");
    }

    @Test
    void siNoSeGuardaNoSeGastaLaInvitacion() {
        store = record -> {
            throw new IllegalStateException("Secret Manager caído");
        };

        assertThat(service().complete(invitation, "AQBcode", "111", "222"))
                .isEqualTo(new Outcome.Rejected(Problem.GUARDADO_FALLIDO, null));
        assertThat(graph.calls).as("el PIN se guarda antes de registrar: sin guardado, no se registra").doesNotContain("register 222");
        assertThat(service().check(invitation).ok()).isTrue();
    }

    /** Si falla el guardado de después del registro, el número ya está registrado y su PIN, guardado: el alta vale. */
    @Test
    void siFallaElGuardadoDeDespuesDelRegistroElAltaValeConElPinYaGuardado() {
        store = record -> {
            saved.add(record);
            if (saved.size() == 2) {
                throw new IllegalStateException("Secret Manager caído");
            }
            return "projects/x/secrets/altas/versions/" + saved.size();
        };
        SignupService service = service();

        assertThat(service.complete(invitation, "AQBcode", "111", "222")).isEqualTo(new Outcome.Done(CENTRO, true, null));

        assertThat(graph.calls).contains("register 222");
        assertThat(saved.getFirst()).satisfies(r -> {
            assertThat(r.registered()).isFalse();
            assertThat(r.registerErrorCode()).isNull();
            assertThat(r.pin()).isEqualTo(graph.pin);
        });
        assertThat(telemetry.of(Signup.class).getLast().result()).isEqualTo(SignupResult.OK);
        assertThat(service.check(invitation)).as("la invitación queda gastada").isEqualTo(new Check(null, Problem.INVITACION_USADA));
    }

    /** Dos canjes a la vez con la misma invitación (dos pestañas): el segundo espera y solo hay un alta. */
    @Test
    void dosCanjesALaVezConLaMismaInvitacionSoloUnoHaceElAlta() {
        SignupService service = service();
        List<Outcome> inner = new ArrayList<>();
        graph.onExchange = () -> inner.add(service.complete(invitation, "AQBotro", "111", "222"));

        assertThat(service.complete(invitation, "AQBcode", "111", "222")).isEqualTo(new Outcome.Done(CENTRO, true, null));

        assertThat(inner).containsExactly(new Outcome.Rejected(Problem.EN_CURSO, null));
        assertThat(graph.calls).filteredOn("exchange"::equals).as("el segundo no llama a Meta").hasSize(1);
        assertThat(saved).as("solo el alta del primero: el PIN y el resultado").hasSize(2);
        assertThat(telemetry.of(Signup.class)).extracting(Signup::result).containsExactly(SignupResult.EN_CURSO, SignupResult.OK);
        // Al acabar, la marca se suelta: otro canje, en el mismo minuto, ya la ve usada (no «en curso»).
        assertThat(service.complete(invitation, "AQBmas", "111", "222")).isEqualTo(new Outcome.Rejected(Problem.INVITACION_USADA, null));
    }

    /** Con el mismo enlace, veinte canjes al día; el siguiente se para sin llamar a Meta, y al día siguiente vuelve a valer. */
    @Test
    void comoMuchoVeinteCanjesPorInvitacionYDiaAntesDeLlamarAMeta() {
        graph.exchangeError = 100;
        SignupService service = service();

        for (int i = 0; i < SignupService.MAX_ATTEMPTS_PER_INVITATION_PER_DAY; i++) {
            assertThat(service.complete(invitation, "AQBcode" + i, "111", "222")).isEqualTo(new Outcome.Rejected(Problem.CANJE_FALLIDO, 100));
            clock.advance(Duration.ofMinutes(1));
        }
        assertThat(graph.calls).filteredOn("exchange"::equals).hasSize(20);

        assertThat(service.complete(invitation, "AQBcode21", "111", "222")).isEqualTo(new Outcome.Rejected(Problem.LIMITE, null));
        assertThat(graph.calls).filteredOn("exchange"::equals).as("sin llamar a Meta").hasSize(20);
        assertThat(telemetry.of(Signup.class).getLast().result()).isEqualTo(SignupResult.LIMITE);
        assertThat(service.check(invitation).ok()).as("la invitación sigue valiendo").isTrue();

        clock.advance(Duration.ofDays(1));
        graph.exchangeError = null;
        assertThat(service.complete(invitation, "AQBbueno", "111", "222")).isInstanceOf(Outcome.Done.class);
    }

    /** Una invitación con la firma falsa (alguien probando enlaces) no deja evento ni llama a nadie. */
    @Test
    void unaInvitacionConLaFirmaFalsaNoDejaEvento() {
        SignupService service = service();

        assertThat(service.check("v1.barberia-centro.ES.1.AAAAAAAAAAA.firmafalsa")).isEqualTo(new Check(null, Problem.INVITACION_INVALIDA));
        assertThat(service.complete("nada", "AQBcode", null, null)).isEqualTo(new Outcome.Rejected(Problem.INVITACION_INVALIDA, null));

        assertThat(telemetry.of(Signup.class)).isEmpty();
        assertThat(graph.calls).isEmpty();
    }

    @Test
    void laInvitacionSoloValeUnaVezYSinCaducar() {
        SignupService service = service();
        assertThat(service.check(invitation)).isEqualTo(new Check(CENTRO, null));

        service.complete(invitation, "AQBcode", "111", "222");
        assertThat(service.check(invitation)).isEqualTo(new Check(null, Problem.INVITACION_USADA));
        assertThat(service.complete(invitation, "AQBcode2", "111", "222"))
                .isEqualTo(new Outcome.Rejected(Problem.INVITACION_USADA, null));

        String fresh = invitations.create(CENTRO, "ES", clock.instant().plus(Duration.ofDays(7)));
        clock.advance(Duration.ofDays(8));
        assertThat(service.check(fresh)).isEqualTo(new Check(null, Problem.INVITACION_CADUCADA));
        assertThat(service.check("v1.barberia-centro.ES.1.AAAAAAAAAAA.firmafalsa")).isEqualTo(new Check(null, Problem.INVITACION_INVALIDA));
        assertThat(service.complete("nada", "AQBcode", null, null)).isEqualTo(new Outcome.Rejected(Problem.INVITACION_INVALIDA, null));
        assertThat(graph.calls).filteredOn("exchange"::equals).hasSize(1);
        assertThat(telemetry.of(Signup.class)).extracting(Signup::result).contains(SignupResult.INVITACION_USADA,
                SignupResult.INVITACION_CADUCADA).doesNotContain(SignupResult.INVITACION_INVALIDA);
    }

    @Test
    void repetirElAltaQuitaLaDesconexionDelNumero() {
        disconnections.record(CENTRO, new AccountDisconnection(AccountKind.PARTNER_REMOVED, DisconnectReason.ACCOUNT_DISCONNECTED,
                Initiator.USER, clock.instant()));

        assertThat(service().complete(invitation, "AQBcode", "111", "222")).isEqualTo(new Outcome.Done(CENTRO, true, null));

        assertThat(disconnections.find(CENTRO)).isEmpty();
    }

    @Test
    void unErrorInesperadoSeRegistraComoErrorYSube() {
        graph.boom = true;

        assertThatThrownBy(() -> service().complete(invitation, "AQBcode", "111", "222")).isInstanceOf(IllegalStateException.class);
        assertThat(telemetry.of(Signup.class)).singleElement().extracting(Signup::result).isEqualTo(SignupResult.ERROR);
    }

    private SignupService service() {
        return new SignupService(new SignupSettings(APP_ID, "123456789012345", "v26.0", null), invitations, graph, store,
                new ConfiguredBusinessRepository(existing), disconnections, usage, notifier, clock, telemetry);
    }

    private static byte[] key() {
        byte[] key = new byte[32];
        Arrays.fill(key, (byte) 7);
        return key;
    }

    /** La Graph API de un negocio con una cuenta (111) y un número (222), configurable. */
    private static final class FakeGraph implements MetaGraphApi {

        final List<String> calls = new ArrayList<>();
        Set<String> wabas = Set.of("111");
        List<String> numbers = List.of("222");
        Set<String> scopes = Set.of(TokenInfo.MESSAGING, TokenInfo.MANAGEMENT);
        String appId = APP_ID;
        boolean valid = true;
        boolean subscribed;
        boolean onBusinessApp;
        Integer exchangeError;
        Integer phoneError;
        Integer registerError;
        boolean boom;
        String pin;
        /** Lo que pasa mientras Meta cambia el code (una sola vez): otro canje a la vez, por ejemplo. */
        Runnable onExchange;

        @Override
        public BusinessToken exchangeCode(String code) {
            calls.add("exchange");
            if (onExchange != null) {
                Runnable once = onExchange;
                onExchange = null;
                once.run();
            }
            if (boom) {
                throw new IllegalStateException("boom");
            }
            if (exchangeError != null) {
                throw new GraphApiException(GraphApiException.Kind.ERROR_CLIENTE, exchangeError);
            }
            return TOKEN;
        }

        @Override
        public TokenInfo debugToken(BusinessToken token) {
            calls.add("debug");
            assertThat(token).isEqualTo(TOKEN);
            return new TokenInfo(valid, appId, scopes, wabas, 0L);
        }

        @Override
        public List<String> phoneNumbersOf(String wabaId, BusinessToken token) {
            calls.add("numbers " + wabaId);
            return numbers;
        }

        @Override
        public PhoneNumberInfo phoneNumber(String phoneNumberId, BusinessToken token) {
            calls.add("numero " + phoneNumberId);
            if (phoneError != null) {
                throw new GraphApiException(GraphApiException.Kind.ERROR_CLIENTE, phoneError);
            }
            return new PhoneNumberInfo(onBusinessApp, "CLOUD_API");
        }

        @Override
        public boolean isAppSubscribed(String wabaId, BusinessToken token) {
            calls.add("subscribed? " + wabaId);
            return subscribed;
        }

        @Override
        public void subscribeApp(String wabaId, BusinessToken token) {
            calls.add("subscribe " + wabaId);
        }

        @Override
        public void registerNumber(String phoneNumberId, String pin, BusinessToken token) {
            calls.add("register " + phoneNumberId);
            this.pin = pin;
            if (registerError != null) {
                throw new GraphApiException(GraphApiException.Kind.ERROR_CLIENTE, registerError);
            }
        }
    }
}
