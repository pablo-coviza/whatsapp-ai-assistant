package com.pablocoviza.assistant.application.service;

import com.pablocoviza.assistant.application.port.in.SignupUseCase;
import com.pablocoviza.assistant.application.port.out.AccountDisconnectionRepository;
import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.port.out.BusinessRepository;
import com.pablocoviza.assistant.application.port.out.GraphApiException;
import com.pablocoviza.assistant.application.port.out.MetaGraphApi;
import com.pablocoviza.assistant.application.port.out.MetaGraphApi.TokenInfo;
import com.pablocoviza.assistant.application.port.out.OperatorNotifier;
import com.pablocoviza.assistant.application.port.out.SignupStore;
import com.pablocoviza.assistant.application.port.out.SignupStore.SignupRecord;
import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.application.service.Invitations.Invitation;
import com.pablocoviza.assistant.application.settings.SignupSettings;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Signup;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.SignupResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.SignupStep;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.BusinessToken;
import com.pablocoviza.assistant.domain.model.OperatorNotice;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * El alta de un negocio con Embedded Signup, en línea (el code caduca a los 30 s, así que no espera a ninguna
 * cola; arquitectura 3.4, en E0). La WABA y el número salen del token (debug_token y la lista de números de la
 * WABA), nunca del navegador: lo que manda la página solo sirve para elegir entre varios y para rechazar el alta
 * si no cuadra. En el log solo van el negocio y el paso; nunca el token, el code ni el PIN. Cada intento emite un
 * evento alta. Si Meta no deja terminar en la ventana (no hay code, así que el canje nunca llega), la página lo
 * avisa y queda el evento y, con código de Meta, un aviso a Pablo.
 */
public class SignupService implements SignupUseCase {

    private static final Logger log = LoggerFactory.getLogger(SignupService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    /** Lo único que se acepta del paso de la ventana de Meta; lo demás se cuenta como «sin paso». */
    private static final Pattern WINDOW_STEP = Pattern.compile("[A-Z_]{1,64}");
    private static final int MAX_META_ERROR = 99_999_999;
    /**
     * Un canje a la vez por invitación: dos a la vez (dos pestañas con el mismo enlace) darían dos altas. La marca «en
     * curso» se suelta al acabar; lleva el minuto por si el proceso muriera a medias (quedaría solo ese minuto).
     */
    static final Duration ATTEMPT_SLOT = Duration.ofMinutes(1);
    /** Canjes por invitación y día antes de llamar a Meta: más que eso es alguien con el enlace probando. */
    public static final int MAX_ATTEMPTS_PER_INVITATION_PER_DAY = 20;

    private final SignupSettings settings;
    private final Invitations invitations;
    private final MetaGraphApi graph;
    private final SignupStore store;
    private final BusinessRepository businesses;
    private final AccountDisconnectionRepository disconnections;
    private final UsageRepository usage;
    private final OperatorNotifier operatorNotifier;
    private final Clock clock;
    private final AttentionTelemetry telemetry;

    public SignupService(SignupSettings settings, Invitations invitations, MetaGraphApi graph, SignupStore store,
            BusinessRepository businesses, AccountDisconnectionRepository disconnections, UsageRepository usage,
            OperatorNotifier operatorNotifier, Clock clock, AttentionTelemetry telemetry) {
        this.settings = settings;
        this.invitations = invitations;
        this.graph = graph;
        this.store = store;
        this.businesses = businesses;
        this.disconnections = disconnections;
        this.usage = usage;
        this.operatorNotifier = operatorNotifier;
        this.clock = clock;
        this.telemetry = telemetry;
    }

    @Override
    public Check check(String invitation) {
        long start = System.nanoTime();
        Check check = validate(invitation).map(i -> new Check(i.business(), null))
                .orElseGet(() -> new Check(null, problemOf(invitation)));
        // Una invitación con la firma falsa no deja evento: alguien probando enlaces no llena la telemetría.
        if (check.problem() != Problem.INVITACION_INVALIDA) {
            telemetry.record(new Signup(check.business(), SignupStep.COMPROBAR,
                    check.ok() ? SignupResult.OK : SignupResult.of(check.problem()), null, null, elapsed(start)));
        }
        return check;
    }

    @Override
    public Check windowClosed(String invitation, String step, Integer errorId) {
        Optional<Invitation> valid = validate(invitation);
        if (valid.isEmpty()) {
            return new Check(null, problemOf(invitation));
        }
        BusinessId business = valid.get().business();
        // Lo que llega es del navegador: solo vale lo que cumple la forma; lo demás es como si no hubiera venido.
        String safeStep = step != null && WINDOW_STEP.matcher(step).matches() ? step : null;
        Integer code = errorId != null && errorId >= 0 && errorId <= MAX_META_ERROR ? errorId : null;
        telemetry.record(new Signup(business, SignupStep.VENTANA,
                code == null ? SignupResult.CANCELADO : SignupResult.ERROR_META, null, code, 0));
        if (code != null) {
            noticeWindowFailed(business, safeStep, code);
        }
        return new Check(business, null);
    }

    /** Una vez al día por negocio: un negocio que insiste no llena el correo de Pablo. */
    private void noticeWindowFailed(BusinessId business, String step, int code) {
        LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        if (!usage.markOnce("alta-ventana:%s:%s".formatted(business.value(), today))) {
            return;
        }
        try {
            operatorNotifier.notify(OperatorNotice.signupWindow(business, ("La ventana de Meta del alta de %s ha fallado"
                    + " con el código %d en el paso %s. Meta no ha dejado terminar al negocio y no ha devuelto ningún"
                    + " code, así que no hay alta. La invitación sigue valiendo: cuando se arregle, el negocio puede"
                    + " repetirlo con el mismo enlace.").formatted(business.value(), code, step == null ? "-" : step)));
        } catch (RuntimeException e) {
            // El evento ya está; un aviso que falla no tiene que tumbar la respuesta de la página.
            log.error("Alta de {}: no se ha podido avisar de la ventana de Meta ({})", business.value(), SafeErrors.describe(e));
        }
    }

    @Override
    public Outcome complete(String invitation, String code, String wabaIdHint, String phoneNumberIdHint) {
        long start = System.nanoTime();
        Optional<Invitation> valid = validate(invitation);
        if (valid.isEmpty()) {
            Problem problem = problemOf(invitation);
            // Con la firma falsa, ni evento (como en check).
            return problem == Problem.INVITACION_INVALIDA
                    ? new Outcome.Rejected(problem, null)
                    : rejected(null, problem, null, start);
        }
        Invitation inv = valid.get();
        BusinessId business = inv.business();
        Instant now = clock.instant();
        // Un canje a la vez por invitación: la marca «en curso» la gana el primero y se suelta al acabar; el segundo
        // espera (revisión del 29/10/2026: la invitación era «de un solo uso» salvo con dos canjes a la vez). Y como
        // mucho MAX_ATTEMPTS_PER_INVITATION_PER_DAY canjes al día con la misma invitación, antes de llamar a Meta.
        String inProgress = "%s:intento:%d".formatted(inv.usageKey(), now.getEpochSecond() / ATTEMPT_SLOT.toSeconds());
        if (!usage.markOnce(inProgress)) {
            return rejected(business, Problem.EN_CURSO, null, start);
        }
        try {
            if (usage.increment("%s:canjes:%s".formatted(inv.usageKey(), LocalDate.ofInstant(now, ZoneOffset.UTC)))
                    > MAX_ATTEMPTS_PER_INVITATION_PER_DAY) {
                return rejected(business, Problem.LIMITE, null, start);
            }
            return rejectedOrDone(inv, code, wabaIdHint, phoneNumberIdHint, start);
        } catch (RuntimeException e) {
            log.error("Alta de {}: error inesperado: {}", business.value(), SafeErrors.describe(e));
            telemetry.record(new Signup(business, SignupStep.CANJE, SignupResult.ERROR, null, null, elapsed(start)));
            throw e;
        } finally {
            usage.unmark(inProgress);
        }
    }

    private Outcome rejectedOrDone(Invitation inv, String code, String wabaIdHint, String phoneNumberIdHint, long start) {
        BusinessId business = inv.business();
        // 1. El code por el token del negocio. Si ha caducado, Meta lo dice y la invitación sigue valiendo.
        BusinessToken token;
        try {
            token = graph.exchangeCode(code);
        } catch (GraphApiException e) {
            log.warn("Alta de {}: el canje del code ha fallado ({})", business.value(), e);
            return rejected(business, Problem.CANJE_FALLIDO, e.metaErrorCode(), start);
        }
        // 2. El token es de esta app, vale y tiene los permisos de WhatsApp (como secretos-meta-staging.sh).
        TokenInfo info;
        try {
            info = graph.debugToken(token);
        } catch (GraphApiException e) {
            log.warn("Alta de {}: debug_token ha fallado ({})", business.value(), e);
            return rejected(business, Problem.TOKEN_INVALIDO, e.metaErrorCode(), start);
        }
        if (!info.valid()) {
            return rejected(business, Problem.TOKEN_INVALIDO, null, start);
        }
        if (!settings.appId().equals(info.appId())) {
            log.warn("Alta de {}: el token es de otra app", business.value());
            return rejected(business, Problem.TOKEN_DE_OTRA_APP, null, start);
        }
        if (!info.hasWhatsAppScopes()) {
            log.warn("Alta de {}: al token le faltan los permisos de WhatsApp", business.value());
            return rejected(business, Problem.SIN_PERMISOS, null, start);
        }
        // 3. La WABA, del token; la del navegador solo decide entre varias y se comprueba.
        Optional<String> waba = pick(info.wabaIds(), wabaIdHint);
        if (waba.isEmpty()) {
            log.warn("Alta de {}: la cuenta de WhatsApp del navegador no cuadra con la del token", business.value());
            return rejected(business, Problem.WABA_NO_CUADRA, null, start);
        }
        // 4. El número, de la lista de la WABA con ese token; el del navegador, igual.
        List<String> numbers;
        try {
            numbers = graph.phoneNumbersOf(waba.get(), token);
        } catch (GraphApiException e) {
            log.warn("Alta de {}: no se han podido leer los números de la cuenta ({})", business.value(), e);
            return rejected(business, Problem.NUMERO_NO_CUADRA, e.metaErrorCode(), start);
        }
        Optional<String> number = pick(Set.copyOf(numbers), phoneNumberIdHint);
        if (number.isEmpty()) {
            log.warn("Alta de {}: el número del navegador no cuadra con los de la cuenta", business.value());
            return rejected(business, Problem.NUMERO_NO_CUADRA, null, start);
        }
        // Un número que ya es de otro negocio no se da de alta aquí (se pisarían los mensajes). Sin tocar nada de
        // Meta ni gastar la invitación: se puede repetir con otro número.
        Optional<Business> owner = businesses.findByPhoneNumberId(number.get());
        if (owner.isPresent() && !owner.get().id().equals(business)) {
            log.warn("Alta de {}: el número elegido ya es del negocio {}", business.value(), owner.get().id().value());
            return rejected(business, Problem.NUMERO_DE_OTRO_NEGOCIO, null, start);
        }
        // 5. Los webhooks de esa cuenta, a esta app (messages y smb_message_echoes son los campos de la app).
        try {
            if (!graph.isAppSubscribed(waba.get(), token)) {
                graph.subscribeApp(waba.get(), token);
            }
        } catch (GraphApiException e) {
            log.warn("Alta de {}: no se ha podido suscribir la app a la cuenta ({})", business.value(), e);
            return rejected(business, Problem.SUSCRIPCION_FALLIDA, e.metaErrorCode(), start);
        }
        // 6. El número, registrado en la Cloud API, salvo que venga de la app WhatsApp Business. El PIN se guarda
        //    antes de mandárselo a Meta (revisión del 29/10/2026): si ese guardado falla, no se ha registrado nada y
        //    la invitación sigue valiendo; si falla el de después, el número está registrado y su PIN, guardado.
        Registration registration = registrationWithoutPin(business, number.get(), token).orElse(null);
        if (registration == null) {
            String pin = "%06d".formatted(RANDOM.nextInt(1_000_000));
            try {
                store.save(record(inv, waba.get(), number.get(), token, new Registration(false, null, false, pin)));
            } catch (RuntimeException e) {
                log.error("Alta de {}: no se ha podido guardar el PIN antes de registrar ({})", business.value(),
                        SafeErrors.describe(e));
                return rejected(business, Problem.GUARDADO_FALLIDO, null, start);
            }
            registration = registerNumber(business, number.get(), token, pin);
        }
        // 7. Todo guardado antes de gastar la invitación: si falla, se puede repetir.
        String saved;
        try {
            saved = store.save(record(inv, waba.get(), number.get(), token, registration));
        } catch (RuntimeException e) {
            if (!registration.registered() || registration.pin() == null) {
                log.error("Alta de {}: no se ha podido guardar ({})", business.value(), SafeErrors.describe(e));
                return rejected(business, Problem.GUARDADO_FALLIDO, null, start);
            }
            // El número ya está registrado y su PIN, en la versión de antes: el alta vale. El cierre
            // (alta-negocio-prd.sh) ve «registrado: false» con PIN y sin código, y manda registrar con ese mismo PIN.
            log.error("Alta de {}: el número quedó registrado pero no se ha podido guardar el resultado ({}); el PIN está"
                    + " en la versión anterior del secreto", business.value(), SafeErrors.describe(e));
            saved = "la versión del PIN";
        }
        if (!usage.markOnce(inv.usageKey())) {
            // Dos canjes a la vez que cayeron en minutos distintos: hay dos altas guardadas y el cierre usa la última.
            log.error("Alta de {}: la invitación ya estaba gastada por otro canje a la vez; hay dos altas guardadas y el"
                    + " cierre usa la última", business.value());
        }
        reconnected(business);
        log.info("Alta de {}: guardada en {} (número registrado: {})", business.value(), saved, registration.registered());
        telemetry.record(new Signup(business, SignupStep.CANJE, SignupResult.OK, registration.registered(),
                registration.errorCode(), elapsed(start)));
        return new Outcome.Done(business, registration.registered(), registration.errorCode());
    }

    /**
     * Un número que viene de la app WhatsApp Business (coexistencia) ya está registrado y la guía de Meta dice que
     * ese paso se salta: sin PIN. Si no se puede saber, tampoco se registra (nunca un PIN a un número que puede
     * estar en la app): queda el código y se mira a mano. En los dos casos, el registro ya está decidido; si no,
     * vacío: hay que registrarlo con un PIN nuevo.
     */
    private Optional<Registration> registrationWithoutPin(BusinessId business, String phoneNumberId, BusinessToken token) {
        boolean onBusinessApp;
        try {
            onBusinessApp = graph.phoneNumber(phoneNumberId, token).onBusinessApp();
        } catch (GraphApiException e) {
            log.warn("Alta de {}: no se ha podido saber si el número viene de la app ({}): no se registra", business.value(), e);
            return Optional.of(new Registration(false, e.metaErrorCode(), false, null));
        }
        if (onBusinessApp) {
            log.info("Alta de {}: el número viene de la app WhatsApp Business: ya está registrado y no se registra",
                    business.value());
            return Optional.of(new Registration(true, null, true, null));
        }
        return Optional.empty();
    }

    /** Con un PIN nuevo (ya guardado); si falla, el alta sigue y se registra a mano con ese PIN. */
    private Registration registerNumber(BusinessId business, String phoneNumberId, BusinessToken token, String pin) {
        try {
            graph.registerNumber(phoneNumberId, pin, token);
            return new Registration(true, null, false, pin);
        } catch (GraphApiException e) {
            log.warn("Alta de {}: el número no se ha podido registrar ({}): se registra a mano", business.value(), e);
            return new Registration(false, e.metaErrorCode(), false, pin);
        }
    }

    private record Registration(boolean registered, Integer errorCode, boolean onBusinessApp, String pin) {
    }

    private SignupRecord record(Invitation inv, String wabaId, String phoneNumberId, BusinessToken token, Registration r) {
        return new SignupRecord(inv.business(), inv.country(), wabaId, phoneNumberId, token, r.pin(), r.registered(),
                r.errorCode(), r.onBusinessApp(), clock.instant());
    }

    /**
     * Un negocio que repite el alta tras desconectar su app vuelve a estar conectado aunque Meta no mande
     * ACCOUNT_RECONNECTED: se quita su desconexión para que el asistente conteste en cuanto se despliegue. El alta ya
     * está guardada: si esto falla, se avisa y se quita a mano (o con la reconexión de Meta).
     */
    private void reconnected(BusinessId business) {
        try {
            disconnections.clear(business);
        } catch (RuntimeException e) {
            log.warn("Alta de {}: no se ha podido quitar su desconexión ({})", business.value(), SafeErrors.describe(e));
        }
    }

    /**
     * Con la lista que da Meta: la pista tiene que estar en ella, o ser la única. Con la lista vacía no hay nada que
     * elegir y la pista del navegador no vale: es lo que dice la página, no Meta, y no se puede comprobar.
     */
    private static Optional<String> pick(Set<String> known, String hint) {
        String given = hint == null || hint.isBlank() ? null : hint.strip();
        if (known.isEmpty()) {
            return Optional.empty();
        }
        if (given != null) {
            return known.contains(given) ? Optional.of(given) : Optional.empty();
        }
        return known.size() == 1 ? Optional.of(known.iterator().next()) : Optional.empty();
    }

    /** Válida, sin caducar y sin usar. */
    private Optional<Invitation> validate(String invitation) {
        return invitations.parse(invitation)
                .filter(i -> !i.expired(clock.instant()))
                .filter(i -> !usage.isMarked(i.usageKey()));
    }

    private Problem problemOf(String invitation) {
        Optional<Invitation> parsed = invitations.parse(invitation);
        if (parsed.isEmpty()) {
            return Problem.INVITACION_INVALIDA;
        }
        if (parsed.get().expired(clock.instant())) {
            return Problem.INVITACION_CADUCADA;
        }
        return Problem.INVITACION_USADA;
    }

    private Outcome rejected(BusinessId business, Problem problem, Integer metaErrorCode, long start) {
        telemetry.record(new Signup(business, SignupStep.CANJE, SignupResult.of(problem), null, metaErrorCode, elapsed(start)));
        return new Outcome.Rejected(problem, metaErrorCode);
    }

    private static long elapsed(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
