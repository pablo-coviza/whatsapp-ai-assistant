package com.pablocoviza.assistant.infrastructure.config;

import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreOptions;
import com.pablocoviza.assistant.application.port.out.AccountDisconnectionRepository;
import com.pablocoviza.assistant.application.port.out.AgendaPort;
import com.pablocoviza.assistant.application.port.out.BusinessPauseRepository;
import com.pablocoviza.assistant.application.port.out.BusinessRepository;
import com.pablocoviza.assistant.application.port.out.DemoLinkRepository;
import com.pablocoviza.assistant.application.port.out.DemoProfileRepository;
import com.pablocoviza.assistant.application.port.out.ExcludedContactRepository;
import com.pablocoviza.assistant.application.port.out.LearnedAnswerRepository;
import com.pablocoviza.assistant.application.port.out.PendingQuestionRepository;
import com.pablocoviza.assistant.driven.firestore.FirestoreAccountDisconnectionRepository;
import com.pablocoviza.assistant.application.port.out.VoiceSwitchRepository;
import com.pablocoviza.assistant.driven.firestore.FirestoreBusinessPauseRepository;
import com.pablocoviza.assistant.driven.firestore.FirestoreVoiceSwitchRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryVoiceSwitchRepository;
import com.pablocoviza.assistant.driven.firestore.FirestoreDemoLinkRepository;
import com.pablocoviza.assistant.driven.firestore.FirestoreDemoProfileRepository;
import com.pablocoviza.assistant.driven.firestore.FirestoreExcludedContactRepository;
import com.pablocoviza.assistant.driven.firestore.FirestoreLearnedAnswerRepository;
import com.pablocoviza.assistant.driven.firestore.FirestorePendingQuestionRepository;
import com.pablocoviza.assistant.driven.firestore.FirestoreTimeouts;
import com.pablocoviza.assistant.driven.memory.InMemoryAccountDisconnectionRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryBusinessPauseRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryDemoLinkRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryDemoProfileRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryExcludedContactRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryLearnedAnswerRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryPendingQuestionRepository;
import com.pablocoviza.assistant.application.port.out.ConsentRepository;
import com.pablocoviza.assistant.application.port.out.ContactActivityRepository;
import com.pablocoviza.assistant.application.port.out.ContactPauseRepository;
import com.pablocoviza.assistant.application.port.out.ConversationRepository;
import com.pablocoviza.assistant.application.service.TextCipher;
import com.pablocoviza.assistant.application.port.out.ContactSaltRepository;
import com.pablocoviza.assistant.application.port.out.ProcessedMessageRepository;
import com.pablocoviza.assistant.application.port.out.ProposalRepository;
import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.domain.agenda.AgendaSettings;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.driven.firestore.FirestoreAgenda;
import com.pablocoviza.assistant.driven.firestore.FirestoreConsentRepository;
import com.pablocoviza.assistant.driven.firestore.FirestoreContactActivityRepository;
import com.pablocoviza.assistant.driven.firestore.FirestoreContactPauseRepository;
import com.pablocoviza.assistant.driven.firestore.FirestoreConversationRepository;
import com.pablocoviza.assistant.driven.firestore.FirestoreContactSaltRepository;
import com.pablocoviza.assistant.driven.firestore.FirestoreProcessedMessageRepository;
import com.pablocoviza.assistant.driven.firestore.FirestoreProposalRepository;
import com.pablocoviza.assistant.driven.firestore.FirestoreUsageRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryAgenda;
import com.pablocoviza.assistant.driven.memory.InMemoryConsentRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryContactActivityRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryContactPauseRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryConversationRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryContactSaltRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryProcessedMessageRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryProposalRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryUsageRepository;
import java.time.Clock;
import java.util.Base64;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Elige dónde viven los contadores según assistant.storage.type. */
public class StorageConfiguration {

    private static final Logger log = LoggerFactory.getLogger(StorageConfiguration.class);

    @Configuration
    @ConditionalOnProperty(name = "assistant.storage.type", havingValue = "memory")
    static class Memory {

        @Bean
        UsageRepository usageRepository() {
            log.warn("Contadores en memoria: válido solo con UNA instancia");
            return new InMemoryUsageRepository();
        }

        /** Sin Firestore no hay script que encienda la voz: se encienden los negocios de assistant.voice.businesses. */
        @Bean
        VoiceSwitchRepository voiceSwitchRepository(AssistantProperties properties) {
            AssistantProperties.Voice voice = properties.voice();
            return new InMemoryVoiceSwitchRepository(voice == null || voice.businesses() == null ? List.of() : voice.businesses());
        }

        @Bean
        ProcessedMessageRepository processedMessageRepository(AssistantProperties properties, Clock clock) {
            return new InMemoryProcessedMessageRepository(properties.processedMessageRetention(), clock);
        }

        @Bean
        ContactSaltRepository contactSaltRepository() {
            return new InMemoryContactSaltRepository();
        }

        @Bean
        ContactPauseRepository contactPauseRepository() {
            return new InMemoryContactPauseRepository();
        }

        @Bean
        ConversationRepository conversationRepository(Clock clock) {
            return new InMemoryConversationRepository(clock);
        }

        @Bean
        AgendaPort agendaPort(Clock clock) {
            return new InMemoryAgenda(clock);
        }

        @Bean
        ConsentRepository consentRepository() {
            return new InMemoryConsentRepository();
        }

        @Bean
        ContactActivityRepository contactActivityRepository() {
            return new InMemoryContactActivityRepository();
        }

        @Bean
        ProposalRepository proposalRepository() {
            return new InMemoryProposalRepository();
        }

        @Bean
        BusinessPauseRepository businessPauseRepository() {
            return new InMemoryBusinessPauseRepository();
        }

        @Bean
        ExcludedContactRepository excludedContactRepository() {
            return new InMemoryExcludedContactRepository();
        }

        @Bean
        PendingQuestionRepository pendingQuestionRepository() {
            return new InMemoryPendingQuestionRepository();
        }

        @Bean
        LearnedAnswerRepository learnedAnswerRepository() {
            return new InMemoryLearnedAnswerRepository();
        }

        @Bean
        AccountDisconnectionRepository accountDisconnectionRepository() {
            return new InMemoryAccountDisconnectionRepository();
        }

        @Bean
        DemoProfileRepository demoProfileRepository() {
            return new InMemoryDemoProfileRepository();
        }

        @Bean
        DemoLinkRepository demoLinkRepository() {
            return new InMemoryDemoLinkRepository();
        }
    }

    @Configuration
    @ConditionalOnProperty(name = "assistant.storage.type", havingValue = "firestore")
    static class FirestoreStorage {

        /** Sin claves: usa las credenciales por defecto (la cuenta de servicio en Cloud Run). */
        @Bean(destroyMethod = "close")
        Firestore firestore(AssistantProperties properties) {
            AssistantProperties.Firestore cfg = properties.storage().firestore();
            if (cfg == null || cfg.project() == null || cfg.project().isBlank()) {
                throw new IllegalStateException("Falta assistant.storage.firestore.project");
            }
            FirestoreOptions.Builder builder = FirestoreTimeouts.apply(FirestoreOptions.getDefaultInstance().toBuilder()
                    .setProjectId(cfg.project()));
            if (cfg.databaseId() != null && !cfg.databaseId().isBlank()) {
                builder.setDatabaseId(cfg.databaseId());
            }
            return builder.build().getService();
        }

        @Bean
        UsageRepository usageRepository(Firestore firestore, Clock clock) {
            return new FirestoreUsageRepository(firestore, clock);
        }

        @Bean
        ProcessedMessageRepository processedMessageRepository(Firestore firestore, AssistantProperties properties) {
            return new FirestoreProcessedMessageRepository(firestore, properties.processedMessageRetention());
        }

        @Bean
        ContactSaltRepository contactSaltRepository(Firestore firestore) {
            return new FirestoreContactSaltRepository(firestore);
        }

        @Bean
        ContactPauseRepository contactPauseRepository(Firestore firestore) {
            return new FirestoreContactPauseRepository(firestore);
        }

        @Bean
        ConversationRepository conversationRepository(Firestore firestore, TextCipher cipher) {
            return new FirestoreConversationRepository(firestore, cipher);
        }

        /** La agenda en Firestore (de pruebas o propia), con la retención de citas de la ficha de cada negocio. */
        @Bean
        AgendaPort agendaPort(Firestore firestore, BusinessRepository businesses, AssistantProperties properties, Clock clock) {
            AssistantProperties.Privacy p = properties.privacy();
            TextCipher phoneCipher = new TextCipher(Base64.getDecoder().decode(p.messageKey()), p.messageKeyVersion(),
                    FirestoreAgenda.PHONE_LABEL);
            return new FirestoreAgenda(firestore, business -> businesses.findById(business)
                    .flatMap(Business::agendaSettings)
                    .map(AgendaSettings::retention)
                    .orElse(AgendaSettings.DEFAULT_RETENTION), phoneCipher, clock);
        }

        @Bean
        ConsentRepository consentRepository(Firestore firestore) {
            return new FirestoreConsentRepository(firestore);
        }

        @Bean
        ContactActivityRepository contactActivityRepository(Firestore firestore) {
            return new FirestoreContactActivityRepository(firestore);
        }

        @Bean
        ProposalRepository proposalRepository(Firestore firestore) {
            return new FirestoreProposalRepository(firestore);
        }

        @Bean
        BusinessPauseRepository businessPauseRepository(Firestore firestore) {
            return new FirestoreBusinessPauseRepository(firestore);
        }

        /** El interruptor de la voz de cada negocio: lo escribe infra/scripts/voz-entrante.sh. */
        @Bean
        VoiceSwitchRepository voiceSwitchRepository(Firestore firestore) {
            return new FirestoreVoiceSwitchRepository(firestore);
        }

        @Bean
        ExcludedContactRepository excludedContactRepository(Firestore firestore) {
            return new FirestoreExcludedContactRepository(firestore);
        }

        /** El teléfono de cada consulta pendiente, cifrado con su propia clave derivada (etiqueta «consultas»). */
        @Bean
        PendingQuestionRepository pendingQuestionRepository(Firestore firestore, AssistantProperties properties) {
            AssistantProperties.Privacy p = properties.privacy();
            return new FirestorePendingQuestionRepository(firestore, new TextCipher(Base64.getDecoder().decode(p.messageKey()),
                    p.messageKeyVersion(), FirestorePendingQuestionRepository.PHONE_LABEL));
        }

        @Bean
        LearnedAnswerRepository learnedAnswerRepository(Firestore firestore) {
            return new FirestoreLearnedAnswerRepository(firestore);
        }

        @Bean
        AccountDisconnectionRepository accountDisconnectionRepository(Firestore firestore) {
            return new FirestoreAccountDisconnectionRepository(firestore);
        }

        /** Los perfiles de demo los escribe el script de la demo; la app solo los lee (demo_profiles, sin caducidad). */
        @Bean
        DemoProfileRepository demoProfileRepository(Firestore firestore) {
            return new FirestoreDemoProfileRepository(firestore);
        }

        @Bean
        DemoLinkRepository demoLinkRepository(Firestore firestore) {
            return new FirestoreDemoLinkRepository(firestore);
        }
    }
}
