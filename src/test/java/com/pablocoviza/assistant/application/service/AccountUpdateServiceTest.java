package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.application.port.out.AccountDisconnectionRepository;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.AccountEvent;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.AccountResult;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.pablocoviza.assistant.domain.model.AccountDisconnection;
import com.pablocoviza.assistant.domain.model.AccountIdSource;
import com.pablocoviza.assistant.domain.model.AccountKind;
import com.pablocoviza.assistant.domain.model.AccountUpdate;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.BusinessNotice;
import com.pablocoviza.assistant.domain.model.DisconnectReason;
import com.pablocoviza.assistant.domain.model.Initiator;
import com.pablocoviza.assistant.domain.model.OperatorNotice;
import com.pablocoviza.assistant.driven.memory.ConfiguredBusinessRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryAccountDisconnectionRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryUsageRepository;
import com.pablocoviza.assistant.support.FakeTelemetry;
import com.pablocoviza.assistant.support.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** El account_update de Meta (coexistencia) frente a las fichas: se anota, se avisa una vez al día y se reanuda. */
class AccountUpdateServiceTest {

    private static final String WABA = "100000000000999";
    private static final String OTHER_WABA = "555555555555";
    private static final BusinessId NORA_ID = new BusinessId("estudio-nora");
    private static final Instant NOW = Instant.parse("2026-10-29T09:15:02Z");
    private static final Business NORA = business("estudio-nora", "Estudio Nora", "1234567890", WABA);

    private final MutableClock clock = new MutableClock(NOW, ZoneId.of("Europe/Madrid"));
    private final InMemoryAccountDisconnectionRepository disconnections = new InMemoryAccountDisconnectionRepository();
    private final InMemoryUsageRepository usage = new InMemoryUsageRepository();
    private final List<OperatorNotice> operatorNotices = new ArrayList<>();
    private final List<BusinessNotice> businessNotices = new ArrayList<>();
    private final List<Business> noticedBusinesses = new ArrayList<>();
    private final FakeTelemetry telemetry = new FakeTelemetry();

    private AccountUpdateService service(Business... businesses) {
        return service(disconnections, businesses);
    }

    private AccountUpdateService service(AccountDisconnectionRepository repository, Business... businesses) {
        return new AccountUpdateService(new ConfiguredBusinessRepository(List.of(businesses)), repository, usage,
                operatorNotices::add, (business, notice) -> {
                    noticedBusinesses.add(business);
                    businessNotices.add(notice);
                }, telemetry, clock);
    }

    private static Business business(String id, String name, String phoneNumberId, String wabaId) {
        return new Business(new BusinessId(id), name, phoneNumberId, "i", "f", "negocio@negocio.example", null, null, null,
                null, null, wabaId);
    }

    private static AccountUpdate removed(Initiator initiator, DisconnectReason reason) {
        return new AccountUpdate(WABA, AccountKind.PARTNER_REMOVED, reason, initiator);
    }

    private static AccountUpdate removedAt(Instant at) {
        return new AccountUpdate(WABA, AccountKind.PARTNER_REMOVED, DisconnectReason.ACCOUNT_DISCONNECTED, Initiator.USER, at);
    }

    private static AccountUpdate reconnectedAt(Instant at) {
        return new AccountUpdate(WABA, AccountKind.ACCOUNT_RECONNECTED, null, null, at);
    }

    @Test
    void unaDesconexionSeAnotaYAvisaAPabloYAlNegocio() {
        service(NORA).record(removed(Initiator.USER, DisconnectReason.ACCOUNT_DISCONNECTED));

        assertThat(disconnections.find(NORA_ID)).contains(new AccountDisconnection(AccountKind.PARTNER_REMOVED,
                DisconnectReason.ACCOUNT_DISCONNECTED, Initiator.USER, NOW));
        assertThat(operatorNotices).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo("numero_desconectado");
            assertThat(notice.business()).isEqualTo(NORA_ID);
            assertThat(notice.subject()).isEqualTo("El WhatsApp de Estudio Nora se ha desconectado");
            assertThat(notice.text()).contains("El negocio ha desconectado su WhatsApp", "se ha desconectado la cuenta",
                    "ya no contesta", "Ajustes > Cuenta > Plataforma para empresas");
        });
        assertThat(businessNotices).containsExactly(
                new BusinessNotice.AssistantDisconnected(Initiator.USER, DisconnectReason.ACCOUNT_DISCONNECTED));
        assertThat(noticedBusinesses).containsExactly(NORA);
        assertThat(telemetry.of(AccountEvent.class)).containsExactly(new AccountEvent(NORA_ID, AccountKind.PARTNER_REMOVED,
                DisconnectReason.ACCOUNT_DISCONNECTED, Initiator.USER, AccountResult.REGISTRADO));
    }

    @Test
    void elAvisoAPabloDiceElMotivoYQuienLoInicioEnPalabrasYSinIdsDeMeta() {
        AccountUpdateService service = service(NORA);

        service.record(new AccountUpdate(WABA, AccountKind.ACCOUNT_OFFBOARDED, DisconnectReason.COMPANION_INACTIVITY,
                Initiator.SYSTEM));
        service.record(new AccountUpdate(WABA, AccountKind.PARTNER_REMOVED, null, null));

        assertThat(operatorNotices).extracting(OperatorNotice::text).satisfiesExactly(
                system -> assertThat(system).contains("WhatsApp ha desconectado el número del negocio",
                        "un dispositivo vinculado lleva demasiado tiempo sin conectarse"),
                unknown -> assertThat(unknown).contains("El número del negocio se ha desconectado de la plataforma.")
                        .doesNotContain("Motivo"));
        assertThat(operatorNotices).allSatisfy(notice -> assertThat(notice.text() + notice.subject())
                .doesNotContain(WABA).doesNotContain("1234567890").doesNotContainPattern("\\d{6,}"));
    }

    @Test
    void elSegundoAvisoDelMismoDiaNoRepiteLosCorreosPeroSiSobrescribeLoAnotado() {
        AccountUpdateService service = service(NORA);
        service.record(removed(Initiator.USER, DisconnectReason.ACCOUNT_DISCONNECTED));

        clock.advance(Duration.ofHours(2));
        service.record(removed(Initiator.SYSTEM, DisconnectReason.PRIMARY_INACTIVITY));

        assertThat(operatorNotices).hasSize(1);
        assertThat(businessNotices).hasSize(1);
        assertThat(disconnections.find(NORA_ID)).contains(new AccountDisconnection(AccountKind.PARTNER_REMOVED,
                DisconnectReason.PRIMARY_INACTIVITY, Initiator.SYSTEM, NOW.plus(Duration.ofHours(2))));
        assertThat(telemetry.of(AccountEvent.class)).as("un evento por aviso, también el repetido").hasSize(2)
                .allSatisfy(event -> assertThat(event.result()).isEqualTo(AccountResult.REGISTRADO));
    }

    @Test
    void otroTipoDeDesconexionElMismoDiaAvisaAPabloPeroNoOtraVezAlNegocio() {
        AccountUpdateService service = service(NORA);
        service.record(removed(Initiator.USER, DisconnectReason.ACCOUNT_DISCONNECTED));

        service.record(new AccountUpdate(WABA, AccountKind.ACCOUNT_OFFBOARDED, null, null));

        assertThat(operatorNotices).hasSize(2);
        assertThat(businessNotices).hasSize(1);
        assertThat(disconnections.find(NORA_ID)).hasValueSatisfying(
                disconnection -> assertThat(disconnection.kind()).isEqualTo(AccountKind.ACCOUNT_OFFBOARDED));
    }

    @Test
    void alDiaSiguienteUtcVuelveAAvisar() {
        AccountUpdateService service = service(NORA);
        clock.set(Instant.parse("2026-10-29T23:59:00Z"));
        service.record(removed(Initiator.USER, DisconnectReason.ACCOUNT_DISCONNECTED));

        clock.set(Instant.parse("2026-10-30T00:01:00Z"));
        service.record(removed(Initiator.USER, DisconnectReason.ACCOUNT_DISCONNECTED));

        assertThat(operatorNotices).hasSize(2);
        assertThat(businessNotices).hasSize(2);
    }

    @Test
    void unaReconexionQuitaLoAnotadoYAvisaAPabloUnaVezAlDia() {
        AccountUpdateService service = service(NORA);
        service.record(removed(Initiator.USER, DisconnectReason.ACCOUNT_DISCONNECTED));
        operatorNotices.clear();
        businessNotices.clear();

        service.record(new AccountUpdate(WABA, AccountKind.ACCOUNT_RECONNECTED, null, null));
        service.record(new AccountUpdate(WABA, AccountKind.ACCOUNT_RECONNECTED, null, null));

        assertThat(disconnections.find(NORA_ID)).isEmpty();
        assertThat(operatorNotices).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo("numero_reconectado");
            assertThat(notice.business()).isEqualTo(NORA_ID);
            assertThat(notice.subject()).isEqualTo("El WhatsApp de Estudio Nora se ha vuelto a conectar");
            assertThat(notice.text()).contains("vuelve a contestar");
        });
        assertThat(businessNotices).isEmpty();
        assertThat(telemetry.of(AccountEvent.class)).extracting(AccountEvent::result)
                .containsExactly(AccountResult.REGISTRADO, AccountResult.REANUDADO, AccountResult.REANUDADO);
    }

    // El orden de los avisos: Meta puede reenviarlos tarde o desordenados, y cada uno trae su hora (entry.time).

    @Test
    void unaDesconexionViejaReenviadaTrasLaReconexionNoVuelveACallarAlNumeroNiAvisa() {
        AccountUpdateService service = service(NORA);
        Instant disconnectedAt = NOW.minusSeconds(600);
        Instant reconnectedAt = NOW.minusSeconds(300);
        service.record(removedAt(disconnectedAt));
        service.record(reconnectedAt(reconnectedAt));
        operatorNotices.clear();
        businessNotices.clear();

        // El reenvío tardío cruza la medianoche UTC: sin el orden, saldrían los dos correos otra vez.
        clock.set(Instant.parse("2026-10-30T00:05:00Z"));
        service.record(removedAt(disconnectedAt));

        assertThat(disconnections.find(NORA_ID)).as("sigue conectado").isEmpty();
        assertThat(operatorNotices).isEmpty();
        assertThat(businessNotices).isEmpty();
        assertThat(telemetry.of(AccountEvent.class)).extracting(AccountEvent::result)
                .containsExactly(AccountResult.REGISTRADO, AccountResult.REANUDADO, AccountResult.IGNORADO);
    }

    @Test
    void unaReconexionQueLlegaAntesQueLaDesconexionMasViejaLaDejaConectado() {
        AccountUpdateService service = service(NORA);

        service.record(reconnectedAt(NOW.minusSeconds(300)));
        service.record(removedAt(NOW.minusSeconds(600)));

        assertThat(disconnections.find(NORA_ID)).isEmpty();
        assertThat(operatorNotices).extracting(OperatorNotice::kind).containsExactly("numero_reconectado");
        assertThat(businessNotices).isEmpty();
        assertThat(telemetry.of(AccountEvent.class)).extracting(AccountEvent::result)
                .containsExactly(AccountResult.REANUDADO, AccountResult.IGNORADO);
    }

    @Test
    void unaReconexionMasViejaQueLaDesconexionAnotadaNoLaQuita() {
        AccountUpdateService service = service(NORA);
        Instant disconnectedAt = NOW.minusSeconds(100);

        service.record(removedAt(disconnectedAt));
        operatorNotices.clear();
        service.record(reconnectedAt(NOW.minusSeconds(900)));

        assertThat(disconnections.find(NORA_ID)).hasValueSatisfying(
                disconnection -> assertThat(disconnection.at()).isEqualTo(disconnectedAt));
        assertThat(operatorNotices).isEmpty();
        assertThat(telemetry.of(AccountEvent.class)).extracting(AccountEvent::result)
                .containsExactly(AccountResult.REGISTRADO, AccountResult.IGNORADO);
    }

    @Test
    void laHoraQueSeAnotaEsLaDeMetaYSinElLaDeRecibirlo() {
        AccountUpdateService service = service(NORA);
        Instant metaTime = NOW.minusSeconds(45);

        service.record(removedAt(metaTime));
        assertThat(disconnections.find(NORA_ID)).hasValueSatisfying(disconnection -> assertThat(disconnection.at()).isEqualTo(metaTime));

        clock.advance(Duration.ofHours(3));
        service.record(new AccountUpdate(WABA, AccountKind.ACCOUNT_OFFBOARDED, null, null));
        assertThat(disconnections.find(NORA_ID)).hasValueSatisfying(disconnection -> {
            assertThat(disconnection.kind()).isEqualTo(AccountKind.ACCOUNT_OFFBOARDED);
            assertThat(disconnection.at()).as("sin hora de Meta, la de recibirlo").isEqualTo(NOW.plus(Duration.ofHours(3)));
        });
    }

    /** Un reloj de Meta adelantado no puede dejar ignorados los avisos siguientes. */
    @Test
    void unaHoraDeMetaEnElFuturoSeTomaComoLaDeRecibirlo() {
        AccountUpdateService service = service(NORA);

        service.record(removedAt(NOW.plus(Duration.ofDays(30))));
        assertThat(disconnections.find(NORA_ID)).hasValueSatisfying(disconnection -> assertThat(disconnection.at()).isEqualTo(NOW));

        clock.advance(Duration.ofMinutes(5));
        service.record(reconnectedAt(null));

        assertThat(disconnections.find(NORA_ID)).isEmpty();
        assertThat(telemetry.of(AccountEvent.class)).extracting(AccountEvent::result)
                .containsExactly(AccountResult.REGISTRADO, AccountResult.REANUDADO);
    }

    /** Meta reintenta el mismo aviso (con la misma hora) tras un 500: no se toma por viejo y completa los avisos. */
    @Test
    void elReintentoDelMismoAvisoConSuHoraCompletaLosCorreos() {
        boolean[] failing = {true};
        InMemoryUsageRepository flakyUsage = new InMemoryUsageRepository() {
            @Override
            public boolean markOnce(String key) {
                if (failing[0]) {
                    throw new IllegalStateException("Firestore caído");
                }
                return super.markOnce(key);
            }
        };
        AccountUpdateService service = new AccountUpdateService(new ConfiguredBusinessRepository(List.of(NORA)), disconnections,
                flakyUsage, operatorNotices::add, (business, notice) -> businessNotices.add(notice), telemetry, clock);
        AccountUpdate update = removedAt(NOW.minusSeconds(30));

        assertThatThrownBy(() -> service.record(update)).isInstanceOf(IllegalStateException.class);
        failing[0] = false;
        service.record(update);

        assertThat(operatorNotices).hasSize(1);
        assertThat(businessNotices).hasSize(1);
        assertThat(telemetry.of(AccountEvent.class)).singleElement().extracting(AccountEvent::result)
                .isEqualTo(AccountResult.REGISTRADO);
    }

    @Test
    void unaReconexionSinDesconexionPreviaNoFalla() {
        service(NORA).record(new AccountUpdate(WABA, AccountKind.ACCOUNT_RECONNECTED, null, null));

        assertThat(disconnections.find(NORA_ID)).isEmpty();
        assertThat(telemetry.of(AccountEvent.class)).singleElement().extracting(AccountEvent::result)
                .isEqualTo(AccountResult.REANUDADO);
    }

    @Test
    void otroTipoDeAccountUpdateSoloDejaSuEvento() {
        service(NORA).record(new AccountUpdate(WABA, AccountKind.OTRO, null, null));

        assertThat(disconnections.find(NORA_ID)).isEmpty();
        assertThat(operatorNotices).isEmpty();
        assertThat(businessNotices).isEmpty();
        assertThat(telemetry.of(AccountEvent.class)).containsExactly(
                new AccountEvent(NORA_ID, AccountKind.OTRO, null, null, AccountResult.IGNORADO));
    }

    @Test
    void otroAvisoNoTocaUnaDesconexionYaAnotada() {
        AccountUpdateService service = service(NORA);
        service.record(removed(Initiator.USER, DisconnectReason.ACCOUNT_DISCONNECTED));

        service.record(new AccountUpdate(WABA, AccountKind.OTRO, null, null));

        assertThat(disconnections.find(NORA_ID)).isPresent();
    }

    @Test
    void unaCuentaQueNoEsDeNingunNegocioSoloDejaEventoYUnAvisoAlDiaASuTipo() {
        AccountUpdateService service = service(NORA);
        AccountUpdate unknown = new AccountUpdate(OTHER_WABA, AccountKind.PARTNER_REMOVED, DisconnectReason.OTRO, Initiator.SYSTEM);

        service.record(unknown);
        service.record(unknown);
        service.record(new AccountUpdate(OTHER_WABA, AccountKind.ACCOUNT_RECONNECTED, null, null));

        assertThat(disconnections.find(NORA_ID)).isEmpty();
        assertThat(businessNotices).isEmpty();
        assertThat(operatorNotices).hasSize(2).allSatisfy(notice -> {
            assertThat(notice.kind()).isEqualTo("cuenta_sin_negocio");
            assertThat(notice.business()).isNull();
            assertThat(notice.text()).contains("una cuenta que no es de ningún negocio de la ficha")
                    .doesNotContain(OTHER_WABA);
        });
        assertThat(operatorNotices.get(0).text()).contains("partner_removed");
        assertThat(operatorNotices.get(1).text()).contains("account_reconnected");
        assertThat(telemetry.of(AccountEvent.class)).hasSize(3).allSatisfy(event -> {
            assertThat(event.business()).isNull();
            assertThat(event.result()).isEqualTo(AccountResult.SIN_NEGOCIO);
        });
    }

    /**
     * Lo que faltó el 22/11/2026: saber qué cuenta llegó. Cada aviso sin negocio deja en el log el id (en grupos de
     * cuatro: nunca 9 dígitos seguidos), de dónde salió y el event de Meta; el aviso a Pablo sigue sin ids.
     */
    @Test
    void unaCuentaQueNoEsDeNingunNegocioDejaEnElLogSuIdDeDondeSalioYElEvent() {
        AccountUpdateService service = service(NORA);

        List<String> logs = logsOf(() -> {
            service.record(new AccountUpdate("1000000000000005", AccountKind.PARTNER_REMOVED,
                    DisconnectReason.ACCOUNT_DISCONNECTED, Initiator.USER, null, AccountIdSource.WABA_INFO, "PARTNER_REMOVED"));
            service.record(new AccountUpdate("1000000000000003", AccountKind.OTRO, null, null, null, AccountIdSource.ENTRY,
                    "PARTNER_APP_INSTALLED"));
            service.record(new AccountUpdate("1000000000000003", AccountKind.OTRO, null, null, null, AccountIdSource.ENTRY,
                    null));
        });

        assertThat(logs).containsExactly(
                "account_update de una cuenta sin negocio: cuenta=1000-0000-0000-0005 origen=waba_info event=PARTNER_REMOVED",
                "account_update de una cuenta sin negocio: cuenta=1000-0000-0000-0003 origen=entry event=PARTNER_APP_INSTALLED",
                "account_update de una cuenta sin negocio: cuenta=1000-0000-0000-0003 origen=entry event=-");
        assertThat(String.join("\n", logs)).doesNotContainPattern("\\d{9,}");
        assertThat(operatorNotices).isNotEmpty().allSatisfy(notice -> assertThat(notice.text() + notice.subject())
                .doesNotContainPattern("\\d{4,}"));
    }

    /** La cuenta de un negocio de la ficha no se escribe en el log. */
    @Test
    void laCuentaDeUnNegocioDeLaFichaNoVaAlLog() {
        AccountUpdateService service = service(NORA);

        List<String> logs = logsOf(() -> {
            service.record(removed(Initiator.USER, DisconnectReason.ACCOUNT_DISCONNECTED));
            service.record(reconnectedAt(NOW.plusSeconds(60)));
        });

        assertThat(logs).isEmpty();
    }

    private static List<String> logsOf(Runnable action) {
        Logger logger = (Logger) LoggerFactory.getLogger(AccountUpdateService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            action.run();
        } finally {
            logger.detachAppender(appender);
        }
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    @Test
    void unaCuentaDeVariosNegociosNoTocaNingunoYAvisaAPabloConSusIds() {
        Business demo = business("barberia-norte", "Barbería Norte", "999", WABA);
        AccountUpdateService service = service(NORA, demo, business("otro", "Otro", "555", OTHER_WABA));

        service.record(removed(Initiator.USER, DisconnectReason.ACCOUNT_DISCONNECTED));
        service.record(removed(Initiator.USER, DisconnectReason.ACCOUNT_DISCONNECTED));

        assertThat(disconnections.find(NORA_ID)).isEmpty();
        assertThat(disconnections.find(demo.id())).isEmpty();
        assertThat(businessNotices).isEmpty();
        assertThat(operatorNotices).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo("cuenta_varios_negocios");
            assertThat(notice.business()).isNull();
            assertThat(notice.text()).contains("barberia-norte, estudio-nora").doesNotContain(WABA).doesNotContain("otro");
        });
        assertThat(telemetry.of(AccountEvent.class)).hasSize(2).allSatisfy(event -> {
            assertThat(event.business()).isNull();
            assertThat(event.result()).isEqualTo(AccountResult.VARIOS_NEGOCIOS);
        });
    }

    @Test
    void soloSeTocaElNegocioDeLaCuenta() {
        Business other = business("otro", "Otro", "555", OTHER_WABA);

        service(NORA, other).record(removed(Initiator.USER, DisconnectReason.ACCOUNT_DISCONNECTED));

        assertThat(disconnections.find(NORA_ID)).isPresent();
        assertThat(disconnections.find(other.id())).isEmpty();
    }

    @Test
    void siFallaElAlmacenLaExcepcionSubeYNoSeAvisaNiSeEmiteNada() {
        AccountDisconnectionRepository broken = new InMemoryAccountDisconnectionRepository() {
            @Override
            public boolean record(BusinessId business, AccountDisconnection disconnection) {
                throw new IllegalStateException("Firestore caído");
            }
        };

        assertThatThrownBy(() -> service(broken, NORA).record(removed(Initiator.USER, DisconnectReason.ACCOUNT_DISCONNECTED)))
                .isInstanceOf(IllegalStateException.class);

        assertThat(operatorNotices).isEmpty();
        assertThat(businessNotices).isEmpty();
        assertThat(telemetry.of(AccountEvent.class)).isEmpty();
    }

    /** Meta reintenta tras el 500: la repetición termina lo que faltaba y no duplica los avisos que ya salieron. */
    @Test
    void elReintentoDeMetaTrasUnFalloCompletaElAvisoSinDuplicar() {
        boolean[] failing = {true};
        AccountDisconnectionRepository flaky = new InMemoryAccountDisconnectionRepository() {
            @Override
            public boolean record(BusinessId business, AccountDisconnection disconnection) {
                if (failing[0]) {
                    throw new IllegalStateException("Firestore caído");
                }
                return super.record(business, disconnection);
            }
        };
        AccountUpdateService service = service(flaky, NORA);
        AccountUpdate update = removed(Initiator.USER, DisconnectReason.ACCOUNT_DISCONNECTED);

        assertThatThrownBy(() -> service.record(update)).isInstanceOf(IllegalStateException.class);
        failing[0] = false;
        service.record(update);

        assertThat(flaky.find(NORA_ID)).isPresent();
        assertThat(operatorNotices).hasSize(1);
        assertThat(businessNotices).hasSize(1);
        assertThat(telemetry.of(AccountEvent.class)).hasSize(1);
    }

    @Test
    void siFallaLaMarcaDeAvisosLaExcepcionTambienSubeYElEstadoYaEstaAnotado() {
        InMemoryUsageRepository brokenUsage = new InMemoryUsageRepository() {
            @Override
            public boolean markOnce(String key) {
                throw new IllegalStateException("Firestore caído");
            }
        };
        AccountUpdateService service = new AccountUpdateService(new ConfiguredBusinessRepository(List.of(NORA)), disconnections,
                brokenUsage, operatorNotices::add, (business, notice) -> businessNotices.add(notice), telemetry, clock);

        assertThatThrownBy(() -> service.record(removed(Initiator.USER, DisconnectReason.ACCOUNT_DISCONNECTED)))
                .isInstanceOf(IllegalStateException.class);

        assertThat(disconnections.find(NORA_ID)).as("lo anotado va antes que los avisos: el asistente ya se calla").isPresent();
        assertThat(telemetry.of(AccountEvent.class)).isEmpty();
    }
}
