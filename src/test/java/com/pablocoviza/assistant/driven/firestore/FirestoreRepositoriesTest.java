package com.pablocoviza.assistant.driven.firestore;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.cloud.Timestamp;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreOptions;
import com.pablocoviza.assistant.application.port.out.AgendaPort;
import com.pablocoviza.assistant.application.port.out.ContactPauseRepository;
import com.pablocoviza.assistant.application.port.out.ContactSaltRepository;
import com.pablocoviza.assistant.application.port.out.ProcessedMessageRepository;
import com.pablocoviza.assistant.application.port.out.ProposalRepository;
import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.driven.contract.AgendaPortContract;
import com.pablocoviza.assistant.application.port.out.ConversationRepository;
import com.pablocoviza.assistant.application.service.TextCipher;
import com.pablocoviza.assistant.domain.model.ConversationTurn;
import com.pablocoviza.assistant.support.TestPrivacyKeys;
import java.util.Map;
import java.util.List;
import com.pablocoviza.assistant.driven.contract.ContactPauseRepositoryContract;
import com.pablocoviza.assistant.driven.contract.ConversationRepositoryContract;
import com.pablocoviza.assistant.driven.contract.ContactSaltRepositoryContract;
import com.pablocoviza.assistant.driven.contract.ProcessedMessageRepositoryContract;
import com.pablocoviza.assistant.driven.contract.ProposalRepositoryContract;
import com.pablocoviza.assistant.domain.agenda.AgendaCustomer;
import com.pablocoviza.assistant.domain.agenda.Interval;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.driven.contract.UsageRepositoryContract;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.google.cloud.firestore.DocumentSnapshot;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import com.pablocoviza.assistant.application.port.out.ConsentRepository;
import com.pablocoviza.assistant.application.port.out.ContactActivityRepository;
import com.pablocoviza.assistant.domain.agenda.AgendaRetention;
import com.pablocoviza.assistant.driven.contract.ConsentRepositoryContract;
import com.pablocoviza.assistant.driven.contract.ContactActivityRepositoryContract;
import java.time.ZoneId;
import com.pablocoviza.assistant.application.port.out.AccountDisconnectionRepository;
import com.pablocoviza.assistant.application.port.out.BusinessPauseRepository;
import com.pablocoviza.assistant.application.port.out.ExcludedContactRepository;
import com.pablocoviza.assistant.application.port.out.LearnedAnswerRepository;
import com.pablocoviza.assistant.application.port.out.PendingQuestionRepository;
import com.pablocoviza.assistant.domain.agenda.AgendaBlock;
import com.pablocoviza.assistant.domain.model.ExcludedContact;
import com.pablocoviza.assistant.domain.model.PendingQuestion;
import com.pablocoviza.assistant.domain.model.AccountDisconnection;
import com.pablocoviza.assistant.domain.model.AccountKind;
import com.pablocoviza.assistant.domain.model.DisconnectReason;
import com.pablocoviza.assistant.domain.model.Initiator;
import com.pablocoviza.assistant.driven.contract.AccountDisconnectionRepositoryContract;
import com.pablocoviza.assistant.driven.contract.BusinessPauseRepositoryContract;
import com.pablocoviza.assistant.driven.contract.ExcludedContactRepositoryContract;
import com.pablocoviza.assistant.driven.contract.LearnedAnswerRepositoryContract;
import com.pablocoviza.assistant.driven.contract.PendingQuestionRepositoryContract;
import com.pablocoviza.assistant.application.port.out.DemoLinkRepository;
import com.pablocoviza.assistant.application.port.out.DemoProfileRepository;
import com.pablocoviza.assistant.domain.model.DemoProfile;
import com.pablocoviza.assistant.driven.contract.DemoLinkRepositoryContract;
import com.pablocoviza.assistant.driven.contract.DemoProfileRepositoryContract;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Los mismos contratos que la versión en memoria, contra el emulador oficial
 * de Firestore. Se ejecutan si FIRESTORE_EMULATOR_HOST está definido; en CI
 * el workflow arranca el emulador.
 */
@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
class FirestoreRepositoriesTest {

    /** El mismo camino que StorageConfiguration: con FIRESTORE_EMULATOR_HOST, va al emulador. */
    private static final Firestore FIRESTORE = FirestoreOptions.getDefaultInstance().toBuilder()
            .setProjectId("asistente-test")
            .build()
            .getService();

    @AfterAll
    static void close() throws Exception {
        FIRESTORE.close();
    }

    @Test
    void laCaducidadDelWamidSeCuentaDesdeElTimestampDeMeta() throws Exception {
        Instant sentAt = Instant.parse("2026-10-01T09:30:00Z");
        String id = "wamid." + UUID.randomUUID();

        new FirestoreProcessedMessageRepository(FIRESTORE, Duration.ofDays(8)).registerIfNew(id, sentAt);

        Timestamp expireAt = FIRESTORE.collection(FirestoreProcessedMessageRepository.PROCESSED_MESSAGES)
                .document(FirestoreProcessedMessageRepository.documentId(id))
                .get().get()
                .getTimestamp("expireAt");
        assertThat(expireAt).isEqualTo(Timestamp.ofTimeSecondsAndNanos(Instant.parse("2026-10-09T09:30:00Z").getEpochSecond(), 0));
    }

    /** Solo el fin de la pausa y su caducidad: ni teléfono, ni texto, ni wamid. */
    @Test
    void laPausaGuardaSoloElFinYLaCaducidad() throws Exception {
        BusinessId business = new BusinessId("negocio-" + UUID.randomUUID().toString().substring(0, 8));
        ContactPseudonym contact = new ContactPseudonym("Q2f9xT_k3LmZ0aB7c-RwYe");
        Instant until = Instant.parse("2026-10-20T10:00:00Z");

        new FirestoreContactPauseRepository(FIRESTORE).extendPause(business, contact, until);

        DocumentSnapshot doc = FIRESTORE.collection(FirestoreContactPauseRepository.CONTACT_PAUSES)
                .document(business.value() + "_" + contact.value()).get().get();
        Timestamp expected = Timestamp.ofTimeSecondsAndNanos(until.getEpochSecond(), 0);
        assertThat(doc.getData()).containsOnlyKeys("until", "expireAt");
        assertThat(doc.getTimestamp("until")).isEqualTo(expected);
        assertThat(doc.getTimestamp("expireAt")).as("la política de TTL borra el documento al acabar la pausa").isEqualTo(expected);
    }

    /**
     * La agenda de pruebas guarda del cliente solo el seudónimo: el teléfono que le llega para Booksy no se
     * escribe en ningún documento. Y cada documento lleva su caducidad.
     */
    @Test
    void laAgendaNoGuardaElTelefonoYCaduca() throws Exception {
        BusinessId business = new BusinessId("negocio-" + UUID.randomUUID().toString().substring(0, 8));
        String phone = "34699" + (100_000 + new java.util.Random().nextInt(900_000));
        Interval slot = new Interval(Instant.parse("2026-10-27T09:00:00Z"), Instant.parse("2026-10-27T09:30:00Z"));
        String key = UUID.randomUUID().toString().replace("-", "").substring(0, 22);

        new FirestoreAgenda(FIRESTORE).book(key, business, "p01", "s01", slot,
                new AgendaCustomer(new ContactPseudonym("Q2f9xT_k3LmZ0aB7c-RwYe"), new ContactId(phone)));

        DocumentSnapshot appointment = FIRESTORE.collection(FirestoreAgenda.APPOINTMENTS).document(key).get().get();
        DocumentSnapshot day = FIRESTORE.collection(FirestoreAgenda.DAYS).document(business.value() + "_p01_2026-10-27").get().get();
        assertThat(appointment.getData()).as("sin cifrador, ni rastro del teléfono").containsOnlyKeys("business", "professional",
                "service", "start", "end", "owner", "status", "byAssistant", "actionKey", "expireAt", "createdAt");
        assertThat(appointment.getData().toString() + day.getData()).doesNotContain(phone);
        assertThat(appointment.getTimestamp("expireAt")).as("7 días después de acabar")
                .isEqualTo(Timestamp.ofTimeSecondsAndNanos(Instant.parse("2026-11-03T09:30:00Z").getEpochSecond(), 0));
        assertThat(day.getTimestamp("expireAt")).as("7 días después de acabar el día UTC")
                .isEqualTo(Timestamp.ofTimeSecondsAndNanos(Instant.parse("2026-11-04T00:00:00Z").getEpochSecond(), 0));
    }

    /** Cada negocio guarda sus citas lo que diga su ficha: la caducidad de la cita y la del día lo llevan. */
    @Test
    void laRetencionDeLasCitasEsLaDelNegocio() throws Exception {
        BusinessId business = new BusinessId("negocio-" + UUID.randomUUID().toString().substring(0, 8));
        Interval slot = new Interval(Instant.parse("2026-10-27T09:00:00Z"), Instant.parse("2026-10-27T09:30:00Z"));
        String key = UUID.randomUUID().toString().replace("-", "").substring(0, 22);

        new FirestoreAgenda(FIRESTORE, b -> b.equals(business) ? Duration.ofDays(30) : Duration.ofDays(7))
                .book(key, business, "p01", "s01", slot, new AgendaCustomer(new ContactPseudonym("Q2f9xT_k3LmZ0aB7c-RwYe"),
                        new ContactId("34699000111")));

        DocumentSnapshot appointment = FIRESTORE.collection(FirestoreAgenda.APPOINTMENTS).document(key).get().get();
        DocumentSnapshot day = FIRESTORE.collection(FirestoreAgenda.DAYS).document(business.value() + "_p01_2026-10-27").get().get();
        assertThat(appointment.getTimestamp("expireAt").getSeconds())
                .isEqualTo(Instant.parse("2026-11-26T09:30:00Z").getEpochSecond());
        assertThat(day.getTimestamp("expireAt").getSeconds())
                .isEqualTo(Instant.parse("2026-11-27T00:00:00Z").getEpochSecond());
    }

    /** El teléfono de la cita se guarda cifrado (docs/recordatorios.md), con cuándo se pidió. */
    @Test
    void elTelefonoDeLaCitaSeGuardaCifrado() throws Exception {
        BusinessId business = new BusinessId("negocio-" + UUID.randomUUID().toString().substring(0, 8));
        Interval slot = new Interval(Instant.parse("2026-10-27T09:00:00Z"), Instant.parse("2026-10-27T09:30:00Z"));
        String key = UUID.randomUUID().toString().replace("-", "").substring(0, 22);
        Clock clock = Clock.fixed(Instant.parse("2026-10-26T08:00:00Z"), ZoneId.of("UTC"));

        agendaConCifrado(clock).book(key, business, "p01", "s01", slot, new AgendaCustomer(new ContactPseudonym("Q2f9xT_k3LmZ0aB7c-RwYe"),
                new ContactId("34699000111")));

        DocumentSnapshot appointment = FIRESTORE.collection(FirestoreAgenda.APPOINTMENTS).document(key).get().get();
        assertThat(appointment.getString("phone")).startsWith("v1:").doesNotContain("34699000111");
        assertThat(appointment.getTimestamp("createdAt").getSeconds()).isEqualTo(clock.instant().getEpochSecond());
        assertThat(agendaConCifrado(clock).startingBetween(slot.start(), slot.end()))
                .filteredOn(c -> c.appointment().business().equals(business))
                .singleElement().satisfies(c -> {
                    assertThat(c.phone()).isEqualTo(new ContactId("34699000111"));
                    assertThat(c.createdAt()).isEqualTo(clock.instant());
                });
        assertThat(new FirestoreAgenda(FIRESTORE).startingBetween(slot.start(), slot.end()))
                .as("sin cifrador no se lee ningún teléfono")
                .filteredOn(c -> c.appointment().business().equals(business)).isEmpty();
    }

    private static FirestoreAgenda agendaConCifrado(Clock clock) {
        return new FirestoreAgenda(FIRESTORE, AgendaRetention.DEFAULT,
                new TextCipher(TestPrivacyKeys.key(7), 1, FirestoreAgenda.PHONE_LABEL), clock);
    }

    @Nested
    class Agenda extends AgendaPortContract {

        @Override
        protected AgendaPort agenda() {
            return agendaConCifrado(Clock.systemUTC());
        }
    }

    @Nested
    class Consents extends ConsentRepositoryContract {

        @Override
        protected ConsentRepository repository() {
            return new FirestoreConsentRepository(FIRESTORE);
        }
    }

    @Nested
    class ContactActivity extends ContactActivityRepositoryContract {

        @Override
        protected ContactActivityRepository repository() {
            return new FirestoreContactActivityRepository(FIRESTORE);
        }
    }

    @Nested
    class Proposals extends ProposalRepositoryContract {

        @Override
        protected ProposalRepository repository() {
            return new FirestoreProposalRepository(FIRESTORE);
        }
    }

    /** El interruptor de la voz: un documento por negocio que escribe voz-entrante.sh y la aplicación solo lee. */
    @Nested
    class VoiceSwitches {

        private final String suffix = UUID.randomUUID().toString().substring(0, 8);

        @Test
        void leeElInterruptorDeCadaNegocioYSinDocumentoNoHayNinguno() throws Exception {
            FirestoreVoiceSwitchRepository repository = new FirestoreVoiceSwitchRepository(FIRESTORE);
            BusinessId on = new BusinessId("voz-on-" + suffix);
            BusinessId off = new BusinessId("demo-voz-off-" + suffix);
            BusinessId odd = new BusinessId("voz-rara-" + suffix);
            BusinessId bare = new BusinessId("voz-sin-campo-" + suffix);
            FIRESTORE.collection(FirestoreVoiceSwitchRepository.VOICE_SWITCHES).document(on.value())
                    .set(Map.of(FirestoreVoiceSwitchRepository.ENABLED, true)).get();
            FIRESTORE.collection(FirestoreVoiceSwitchRepository.VOICE_SWITCHES).document(off.value())
                    .set(Map.of(FirestoreVoiceSwitchRepository.ENABLED, false)).get();
            FIRESTORE.collection(FirestoreVoiceSwitchRepository.VOICE_SWITCHES).document(odd.value())
                    .set(Map.of(FirestoreVoiceSwitchRepository.ENABLED, "true")).get();
            FIRESTORE.collection(FirestoreVoiceSwitchRepository.VOICE_SWITCHES).document(bare.value())
                    .set(Map.of("updatedAt", "2026-11-13T12:00:00Z")).get();

            assertThat(repository.voiceEnabled(on)).contains(true);
            assertThat(repository.voiceEnabled(off)).contains(false);
            assertThat(repository.voiceEnabled(odd)).as("un texto no es un sí: con documento y sin un sí, apagado")
                    .contains(false);
            assertThat(repository.voiceEnabled(bare)).as("un documento sin el campo tampoco es un sí").contains(false);
            assertThat(repository.voiceEnabled(new BusinessId("voz-nadie-" + suffix))).isEmpty();
        }
    }

    /** Veinte audios a la vez contra Firestore: la reserva es una transacción y el tope no se cuela. */
    @Nested
    class VoiceQuotas extends com.pablocoviza.assistant.driven.contract.VoiceQuotaContract {

        @Override
        protected UsageRepository repository() {
            return new FirestoreUsageRepository(FIRESTORE, Clock.systemUTC());
        }
    }

    @Nested
    class Usage extends UsageRepositoryContract {

        @Override
        protected UsageRepository repository() {
            return new FirestoreUsageRepository(FIRESTORE, Clock.systemUTC());
        }
    }

    @Nested
    class ContactSalts extends ContactSaltRepositoryContract {

        @Override
        protected ContactSaltRepository repository() {
            return new FirestoreContactSaltRepository(FIRESTORE);
        }
    }

    @Nested
    class ProcessedMessages extends ProcessedMessageRepositoryContract {

        @Override
        protected ProcessedMessageRepository repository() {
            return new FirestoreProcessedMessageRepository(FIRESTORE, Duration.ofDays(8));
        }
    }

    @Nested
    class ContactPauses extends ContactPauseRepositoryContract {

        @Override
        protected ContactPauseRepository repository() {
            return new FirestoreContactPauseRepository(FIRESTORE);
        }
    }

    @Nested
    class Conversations extends ConversationRepositoryContract {

        @Override
        protected ConversationRepository repository() {
            return new FirestoreConversationRepository(FIRESTORE, new TextCipher(TestPrivacyKeys.key(7), 1));
        }
    }

    /** Lo que queda en Firestore de una conversación: texto cifrado con su versión de clave, y la caducidad. */
    @Test
    void laConversacionSeGuardaCifradaYConCaducidad() throws Exception {
        BusinessId business = new BusinessId("negocio-" + UUID.randomUUID().toString().substring(0, 8));
        ContactPseudonym contact = new ContactPseudonym(UUID.randomUUID().toString().replace("-", "").substring(0, 22));
        Instant at = Instant.parse("2026-10-26T10:00:00Z");

        new FirestoreConversationRepository(FIRESTORE, new TextCipher(TestPrivacyKeys.key(7), 1)).append(business, contact,
                List.of(new ConversationTurn(ConversationTurn.Speaker.CLIENTE, "¿Cuánto cuesta un facial?", at)), 8,
                at.minus(Duration.ofHours(24)), at.plus(Duration.ofHours(24)));

        DocumentSnapshot doc = FIRESTORE.collection(FirestoreConversationRepository.CONVERSATIONS)
                .document(business.value() + "_" + contact.value()).get().get();
        assertThat(doc.getTimestamp("expireAt").getSeconds()).isEqualTo(at.plus(Duration.ofHours(24)).getEpochSecond());
        assertThat(doc.toString()).doesNotContain("facial");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> turns = (List<Map<String, Object>>) doc.get("turns");
        assertThat(turns).singleElement().satisfies(turn -> {
            assertThat(turn.get("de")).isEqualTo("cliente");
            assertThat((String) turn.get("texto")).startsWith("v1:").doesNotContain("facial");
        });
        // Con otra clave no se lee nada, y no falla.
        assertThat(new FirestoreConversationRepository(FIRESTORE, new TextCipher(TestPrivacyKeys.key(8), 1))
                .recent(business, contact, at.minusSeconds(1))).isEmpty();
    }

    @Nested
    class BusinessPauses extends BusinessPauseRepositoryContract {

        @Override
        protected BusinessPauseRepository repository() {
            return new FirestoreBusinessPauseRepository(FIRESTORE);
        }
    }

    @Nested
    class ExcludedContacts extends ExcludedContactRepositoryContract {

        @Override
        protected ExcludedContactRepository repository() {
            return new FirestoreExcludedContactRepository(FIRESTORE);
        }
    }

    @Nested
    class PendingQuestions extends PendingQuestionRepositoryContract {

        @Override
        protected PendingQuestionRepository repository() {
            return new FirestorePendingQuestionRepository(FIRESTORE,
                    new TextCipher(TestPrivacyKeys.key(7), 1, FirestorePendingQuestionRepository.PHONE_LABEL));
        }
    }

    @Nested
    class LearnedAnswers extends LearnedAnswerRepositoryContract {

        @Override
        protected LearnedAnswerRepository repository() {
            return new FirestoreLearnedAnswerRepository(FIRESTORE);
        }
    }

    /** La consulta pendiente guarda el teléfono cifrado con su propia etiqueta, y caduca a los 7 días de la pregunta. */
    @Test
    void laConsultaPendienteGuardaElTelefonoCifradoYCaduca() throws Exception {
        BusinessId business = new BusinessId("negocio-" + UUID.randomUUID().toString().substring(0, 8));
        Instant askedAt = Instant.parse("2026-10-28T08:00:00Z");
        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        TextCipher cipher = new TextCipher(TestPrivacyKeys.key(7), 1, FirestorePendingQuestionRepository.PHONE_LABEL);
        PendingQuestion question = new PendingQuestion(id, business, new ContactPseudonym("Q2f9xT_k3LmZ0aB7c-RwYe"), "111",
                new ContactId("34699000111"), askedAt, PendingQuestion.Status.PENDIENTE);

        new FirestorePendingQuestionRepository(FIRESTORE, cipher).create(question);

        DocumentSnapshot doc = FIRESTORE.collection(FirestorePendingQuestionRepository.PENDING_QUESTIONS).document(id).get().get();
        assertThat(doc.getData()).containsOnlyKeys("business", "contact", "hint", "phone", "askedAt", "status", "expireAt");
        assertThat(doc.getString("phone")).startsWith("v1:").doesNotContain("34699000111");
        assertThat(doc.getTimestamp("expireAt").getSeconds()).isEqualTo(askedAt.plus(Duration.ofDays(7)).getEpochSecond());
        assertThat(new FirestorePendingQuestionRepository(FIRESTORE, cipher).find(business, id)).contains(question);
        // Con la clave de la agenda (otra etiqueta) no se lee, y no falla.
        assertThat(new FirestorePendingQuestionRepository(FIRESTORE, new TextCipher(TestPrivacyKeys.key(7), 1, FirestoreAgenda.PHONE_LABEL))
                .find(business, id)).isEmpty();
    }

    /** El excluido guarda las tres cifras y nunca el número; el bloqueo, lo suyo y la caducidad de las citas. */
    @Test
    void elExcluidoYElBloqueoNoGuardanTelefonosYCaducan() throws Exception {
        BusinessId business = new BusinessId("negocio-" + UUID.randomUUID().toString().substring(0, 8));
        ContactPseudonym contact = new ContactPseudonym("Q2f9xT_k3LmZ0aB7c-RwYe");
        Instant since = Instant.parse("2026-10-28T08:00:00Z");

        new FirestoreExcludedContactRepository(FIRESTORE).exclude(business, new ExcludedContact(contact, "111", since));
        AgendaBlock block = new FirestoreAgenda(FIRESTORE).block("bloqueo-" + UUID.randomUUID().toString().substring(0, 8), business, "p01",
                new Interval(Instant.parse("2026-10-29T09:00:00Z"), Instant.parse("2026-10-29T10:00:00Z")), AgendaBlock.Reason.HUECO);

        DocumentSnapshot excluded = FIRESTORE.collection(FirestoreExcludedContactRepository.EXCLUDED_CONTACTS)
                .document(business.value() + "_" + contact.value()).get().get();
        assertThat(excluded.getData()).containsOnlyKeys("business", "contact", "hint", "since", "expireAt");
        assertThat(excluded.getTimestamp("expireAt").getSeconds()).isEqualTo(since.plus(Duration.ofDays(365)).getEpochSecond());
        DocumentSnapshot stored = FIRESTORE.collection(FirestoreAgenda.BLOCKS).document(block.id()).get().get();
        assertThat(stored.getData()).containsOnlyKeys("business", "professional", "start", "end", "reason", "createdAt", "expireAt");
        assertThat(stored.getTimestamp("expireAt").getSeconds()).as("como una cita: 7 días después de acabar")
                .isEqualTo(Instant.parse("2026-11-05T10:00:00Z").getEpochSecond());
        DocumentSnapshot day = FIRESTORE.collection(FirestoreAgenda.DAYS).document(business.value() + "_p01_2026-10-29").get().get();
        assertThat(day.exists()).as("el bloqueo entra en el día en la misma transacción").isTrue();
    }

    @Nested
    class AccountDisconnections extends AccountDisconnectionRepositoryContract {

        @Override
        protected AccountDisconnectionRepository repository() {
            return new FirestoreAccountDisconnectionRepository(FIRESTORE);
        }
    }

    /**
     * La desconexión guarda lo mínimo, sin ids de Meta ni teléfonos, y caduca a los 90 días de anotarse; con ella, la
     * hora del último aviso (lastEventAt), que se queda al reconectarse para ignorar un aviso reenviado más viejo.
     */
    @Test
    void laDesconexionGuardaLoMinimoYCaducaALos90Dias() throws Exception {
        BusinessId business = new BusinessId("negocio-" + UUID.randomUUID().toString().substring(0, 8));
        Instant at = Instant.parse("2026-10-29T09:15:02Z");
        FirestoreAccountDisconnectionRepository repository = new FirestoreAccountDisconnectionRepository(FIRESTORE);

        repository.record(business, new AccountDisconnection(AccountKind.PARTNER_REMOVED, DisconnectReason.ACCOUNT_DISCONNECTED,
                Initiator.USER, at));

        DocumentSnapshot doc = FIRESTORE.collection(FirestoreAccountDisconnectionRepository.ACCOUNT_DISCONNECTIONS)
                .document(business.value()).get().get();
        assertThat(doc.getData()).containsOnlyKeys("tipo", "motivo", "iniciadoPor", "at", "lastEventAt", "expireAt");
        assertThat(doc.getString("tipo")).isEqualTo("PARTNER_REMOVED");
        assertThat(doc.getTimestamp("at").getSeconds()).isEqualTo(at.getEpochSecond());
        assertThat(doc.getTimestamp("lastEventAt").getSeconds()).isEqualTo(at.getEpochSecond());
        assertThat(doc.getTimestamp("expireAt").getSeconds()).isEqualTo(at.plus(Duration.ofDays(90)).getEpochSecond());

        // Sin motivo ni iniciador no quedan esos campos, y una desconexión nueva sustituye a la anterior entera.
        repository.record(business, new AccountDisconnection(AccountKind.ACCOUNT_OFFBOARDED, null, null, at.plusSeconds(60)));
        assertThat(FIRESTORE.collection(FirestoreAccountDisconnectionRepository.ACCOUNT_DISCONNECTIONS)
                .document(business.value()).get().get().getData()).containsOnlyKeys("tipo", "at", "lastEventAt", "expireAt");
    }

    /** Al reconectarse se van el tipo, el motivo y el iniciador; el documento se queda con la hora del último aviso. */
    @Test
    void alReconectarseElDocumentoSeQuedaSoloConLaHoraDelUltimoAviso() throws Exception {
        BusinessId business = new BusinessId("negocio-" + UUID.randomUUID().toString().substring(0, 8));
        Instant at = Instant.parse("2026-10-29T09:15:02Z");
        FirestoreAccountDisconnectionRepository repository = new FirestoreAccountDisconnectionRepository(FIRESTORE);
        repository.record(business, new AccountDisconnection(AccountKind.PARTNER_REMOVED, DisconnectReason.ACCOUNT_DISCONNECTED,
                Initiator.USER, at));

        assertThat(repository.reconnect(business, at.plusSeconds(60))).isTrue();

        DocumentSnapshot doc = FIRESTORE.collection(FirestoreAccountDisconnectionRepository.ACCOUNT_DISCONNECTIONS)
                .document(business.value()).get().get();
        assertThat(doc.getData()).containsOnlyKeys("lastEventAt", "expireAt");
        assertThat(doc.getTimestamp("lastEventAt").getSeconds()).isEqualTo(at.plusSeconds(60).getEpochSecond());
        assertThat(doc.getTimestamp("expireAt").getSeconds())
                .isEqualTo(at.plusSeconds(60).plus(Duration.ofDays(90)).getEpochSecond());
        assertThat(repository.find(business)).isEmpty();
        assertThat(repository.record(business, new AccountDisconnection(AccountKind.PARTNER_REMOVED, null, null, at))).isFalse();
    }

    /** Un documento de antes de lastEventAt (solo la desconexión) ordena por su hora de anotarse. */
    @Test
    void unDocumentoSinLastEventAtOrdenaPorLaHoraDeLaDesconexion() throws Exception {
        BusinessId business = new BusinessId("negocio-" + UUID.randomUUID().toString().substring(0, 8));
        Instant at = Instant.parse("2026-10-29T09:15:02Z");
        FIRESTORE.collection(FirestoreAccountDisconnectionRepository.ACCOUNT_DISCONNECTIONS).document(business.value())
                .set(Map.of("tipo", "PARTNER_REMOVED", "at", Timestamp.ofTimeSecondsAndNanos(at.getEpochSecond(), 0))).get();
        FirestoreAccountDisconnectionRepository repository = new FirestoreAccountDisconnectionRepository(FIRESTORE);

        assertThat(repository.reconnect(business, at.minusSeconds(1))).as("más vieja que la anotada").isFalse();
        assertThat(repository.find(business)).isPresent();
        assertThat(repository.reconnect(business, at.plusSeconds(1))).isTrue();
        assertThat(repository.find(business)).isEmpty();
    }

    /** Un documento con un valor que esta versión no conoce no tumba la lectura: sigue siendo una desconexión. */
    @Test
    void unDocumentoConValoresDesconocidosSeLeeComoDesconexion() throws Exception {
        BusinessId business = new BusinessId("negocio-" + UUID.randomUUID().toString().substring(0, 8));
        Instant at = Instant.parse("2026-10-29T09:15:02Z");
        FIRESTORE.collection(FirestoreAccountDisconnectionRepository.ACCOUNT_DISCONNECTIONS).document(business.value())
                .set(Map.of("tipo", "TIPO_NUEVO", "motivo", "MOTIVO_NUEVO", "iniciadoPor", "ALGUIEN",
                        "at", Timestamp.ofTimeSecondsAndNanos(at.getEpochSecond(), 0))).get();

        assertThat(new FirestoreAccountDisconnectionRepository(FIRESTORE).find(business)).contains(
                new AccountDisconnection(AccountKind.PARTNER_REMOVED, null, null, at));
    }

    @Nested
    class DemoLinks extends DemoLinkRepositoryContract {

        @Override
        protected DemoLinkRepository repository() {
            return new FirestoreDemoLinkRepository(FIRESTORE);
        }
    }

    /** El vínculo guarda la demo y su final, y caduca justo al acabar; ni teléfono ni nada del contacto, salvo su seudónimo. */
    @Test
    void elVinculoDeUnaDemoGuardaSoloLaDemoElFinYLaCaducidad() throws Exception {
        BusinessId base = new BusinessId("base-" + UUID.randomUUID().toString().substring(0, 8));
        ContactPseudonym contact = new ContactPseudonym("Q2f9xT_k3LmZ0aB7c-RwYe");
        Instant until = Instant.parse("2026-11-05T10:00:00Z");

        new FirestoreDemoLinkRepository(FIRESTORE).link(base, contact, "peluqueria-lola", until);

        DocumentSnapshot doc = FIRESTORE.collection(FirestoreDemoLinkRepository.DEMO_LINKS)
                .document(base.value() + "_" + contact.value()).get().get();
        Timestamp expected = Timestamp.ofTimeSecondsAndNanos(until.getEpochSecond(), 0);
        assertThat(doc.getData()).containsOnlyKeys("demo", "until", "expireAt");
        assertThat(doc.getString("demo")).isEqualTo("peluqueria-lola");
        assertThat(doc.getTimestamp("until")).isEqualTo(expected);
        assertThat(doc.getTimestamp("expireAt")).as("la política de TTL borra el documento al acabar el vínculo").isEqualTo(expected);
    }

    /** El TTL de Firestore tarda hasta un día en borrar: un documento vencido que sigue ahí no es un vínculo. */
    @Test
    void unDocumentoVencidoQueSigueEnFirestoreNoEsUnVinculo() throws Exception {
        BusinessId base = new BusinessId("base-" + UUID.randomUUID().toString().substring(0, 8));
        ContactPseudonym contact = new ContactPseudonym("Q2f9xT_k3LmZ0aB7c-RwYe");
        Instant until = Instant.parse("2026-10-29T10:00:00Z");
        Timestamp end = Timestamp.ofTimeSecondsAndNanos(until.getEpochSecond(), 0);
        FIRESTORE.collection(FirestoreDemoLinkRepository.DEMO_LINKS).document(base.value() + "_" + contact.value())
                .set(Map.of("demo", "peluqueria-lola", "until", end, "expireAt", end)).get();
        FirestoreDemoLinkRepository repository = new FirestoreDemoLinkRepository(FIRESTORE);

        assertThat(repository.demoOf(base, contact, until.minusSeconds(1))).contains("peluqueria-lola");
        assertThat(repository.demoOf(base, contact, until.plusSeconds(1))).isEmpty();
    }

    @Nested
    class DemoProfiles extends DemoProfileRepositoryContract {

        @Override
        protected DemoProfileRepository repository() {
            return new FirestoreDemoProfileRepository(FIRESTORE);
        }
    }

    /**
     * El perfil de demo es un documento con ficha (el YAML), version (entero) y updatedAt (timestamp), sin expireAt: datos
     * públicos del negocio que borra el script; su caducidad de 30 días la cuenta la app desde updatedAt. Un documento
     * escrito como lo escribe el script, por REST (un timestampValue «…Z» en segundos), se lee igual.
     */
    @Test
    void elPerfilDeDemoSeGuardaConFichaVersionYHoraDeSubidaYSinCaducidad() throws Exception {
        String id = "t" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        FirestoreDemoProfileRepository repository = new FirestoreDemoProfileRepository(FIRESTORE);
        Instant uploaded = Instant.parse("2026-11-05T10:15:30Z");

        repository.save(new DemoProfile(id, 3, "assistant:\n  businesses: []\n", uploaded));

        DocumentSnapshot doc = FIRESTORE.collection(FirestoreDemoProfileRepository.DEMO_PROFILES).document(id).get().get();
        assertThat(doc.getData()).containsOnlyKeys("ficha", "version", "updatedAt");
        assertThat(doc.getString("ficha")).isEqualTo("assistant:\n  businesses: []\n");
        assertThat(doc.getLong("version")).isEqualTo(3L);
        assertThat(doc.getTimestamp("updatedAt")).isEqualTo(Timestamp.ofTimeSecondsAndNanos(uploaded.getEpochSecond(), 0));

        String scripted = "t" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        Timestamp now = Timestamp.ofTimeSecondsAndNanos(Instant.now().getEpochSecond(), 0);
        FIRESTORE.collection(FirestoreDemoProfileRepository.DEMO_PROFILES).document(scripted)
                .set(Map.of("ficha", "Desde el script.", "version", 7L, "updatedAt", now)).get();
        assertThat(repository.find(scripted)).contains(new DemoProfile(scripted, 7, "Desde el script.",
                Instant.ofEpochSecond(now.getSeconds())));
    }

    /** Sin ficha, sin versión o sin la hora de la subida (de la que se cuenta la caducidad), es un error y no un perfil. */
    @Test
    void unPerfilDeDemoSinFichaSinVersionOSinHoraDeSubidaEsUnErrorYNoUnPerfilVacio() throws Exception {
        List<Map<String, Object>> broken = List.of(
                Map.of("version", 1L, "updatedAt", Timestamp.now()),
                Map.of("ficha", "Sin versión.", "updatedAt", Timestamp.now()),
                Map.of("ficha", "Sin hora de subida.", "version", 1L));
        for (Map<String, Object> fields : broken) {
            String id = "t" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
            FIRESTORE.collection(FirestoreDemoProfileRepository.DEMO_PROFILES).document(id).set(fields).get();

            assertThatThrownBy(() -> new FirestoreDemoProfileRepository(FIRESTORE).find(id)).as(fields.keySet().toString())
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining(id);
        }
    }
}
