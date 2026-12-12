package com.pablocoviza.assistant.driven.memory;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.AgendaPort;
import com.pablocoviza.assistant.application.port.out.ContactPauseRepository;
import com.pablocoviza.assistant.application.port.out.ConversationRepository;
import com.pablocoviza.assistant.application.port.out.ContactSaltRepository;
import com.pablocoviza.assistant.application.port.out.ProcessedMessageRepository;
import com.pablocoviza.assistant.application.port.out.ProposalRepository;
import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.driven.contract.AgendaPortContract;
import com.pablocoviza.assistant.driven.contract.ContactPauseRepositoryContract;
import com.pablocoviza.assistant.driven.contract.ConversationRepositoryContract;
import com.pablocoviza.assistant.driven.contract.ContactSaltRepositoryContract;
import com.pablocoviza.assistant.driven.contract.ProcessedMessageRepositoryContract;
import com.pablocoviza.assistant.driven.contract.ProposalRepositoryContract;
import com.pablocoviza.assistant.driven.contract.UsageRepositoryContract;
import com.pablocoviza.assistant.support.MutableClock;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import com.pablocoviza.assistant.application.port.out.ConsentRepository;
import com.pablocoviza.assistant.application.port.out.ContactActivityRepository;
import com.pablocoviza.assistant.driven.contract.ConsentRepositoryContract;
import com.pablocoviza.assistant.driven.contract.ContactActivityRepositoryContract;
import com.pablocoviza.assistant.application.port.out.AccountDisconnectionRepository;
import com.pablocoviza.assistant.application.port.out.BusinessPauseRepository;
import com.pablocoviza.assistant.application.port.out.ExcludedContactRepository;
import com.pablocoviza.assistant.application.port.out.LearnedAnswerRepository;
import com.pablocoviza.assistant.application.port.out.PendingQuestionRepository;
import com.pablocoviza.assistant.driven.contract.AccountDisconnectionRepositoryContract;
import com.pablocoviza.assistant.driven.contract.BusinessPauseRepositoryContract;
import com.pablocoviza.assistant.driven.contract.ExcludedContactRepositoryContract;
import com.pablocoviza.assistant.driven.contract.LearnedAnswerRepositoryContract;
import com.pablocoviza.assistant.driven.contract.PendingQuestionRepositoryContract;
import com.pablocoviza.assistant.application.port.out.DemoLinkRepository;
import com.pablocoviza.assistant.application.port.out.DemoProfileRepository;
import com.pablocoviza.assistant.driven.contract.DemoLinkRepositoryContract;
import com.pablocoviza.assistant.driven.contract.DemoProfileRepositoryContract;

class InMemoryRepositoriesTest {

    @Test
    void elWamidSeRecuerdaOchoDiasDesdeElTimestampDeMetaAunqueSeAtiendaTarde() {
        Instant sentAt = Instant.parse("2026-10-01T09:30:00Z");
        MutableClock clock = new MutableClock(sentAt.plus(Duration.ofDays(1)), ZoneOffset.UTC);
        InMemoryProcessedMessageRepository repository = new InMemoryProcessedMessageRepository(Duration.ofDays(8), clock);

        assertThat(repository.registerIfNew("wamid.tarde", sentAt)).isTrue();
        clock.advance(Duration.ofDays(7).minusSeconds(1));
        assertThat(repository.registerIfNew("wamid.tarde", sentAt)).isFalse();
        clock.advance(Duration.ofSeconds(1));
        assertThat(repository.registerIfNew("wamid.tarde", sentAt)).isTrue();
    }

    @Test
    void unaReferenciaCaducadaYaNoEstaRegistrada() {
        Instant sentAt = Instant.parse("2026-10-01T09:30:00Z");
        MutableClock clock = new MutableClock(sentAt, ZoneOffset.UTC);
        InMemoryProcessedMessageRepository repository = new InMemoryProcessedMessageRepository(Duration.ofDays(8), clock);

        repository.registerIfNew("wamid.x", sentAt);
        clock.advance(Duration.ofDays(8).minusSeconds(1));
        assertThat(repository.isRegistered("wamid.x")).isTrue();
        clock.advance(Duration.ofSeconds(1));
        assertThat(repository.isRegistered("wamid.x")).isFalse();
    }

    @Nested
    class VoiceQuotas extends com.pablocoviza.assistant.driven.contract.VoiceQuotaContract {

        @Override
        protected UsageRepository repository() {
            return new InMemoryUsageRepository();
        }
    }

    @Nested
    class Usage extends UsageRepositoryContract {

        private final InMemoryUsageRepository repository = new InMemoryUsageRepository();

        @Override
        protected UsageRepository repository() {
            return repository;
        }
    }

    @Nested
    class ContactSalts extends ContactSaltRepositoryContract {

        private final InMemoryContactSaltRepository repository = new InMemoryContactSaltRepository();

        @Override
        protected ContactSaltRepository repository() {
            return repository;
        }
    }

    @Nested
    class ProcessedMessages extends ProcessedMessageRepositoryContract {

        private final InMemoryProcessedMessageRepository repository =
                new InMemoryProcessedMessageRepository(Duration.ofDays(8), Clock.systemUTC());

        @Override
        protected ProcessedMessageRepository repository() {
            return repository;
        }
    }

    @Nested
    class ContactPauses extends ContactPauseRepositoryContract {

        private final InMemoryContactPauseRepository repository = new InMemoryContactPauseRepository();

        @Override
        protected ContactPauseRepository repository() {
            return repository;
        }
    }

    @Nested
    class Conversations extends ConversationRepositoryContract {

        private final InMemoryConversationRepository repository = new InMemoryConversationRepository(Clock.systemUTC());

        @Override
        protected ConversationRepository repository() {
            return repository;
        }
    }

    @Nested
    class Agenda extends AgendaPortContract {

        private final InMemoryAgenda agenda = new InMemoryAgenda();

        @Override
        protected AgendaPort agenda() {
            return agenda;
        }
    }

    @Nested
    class Proposals extends ProposalRepositoryContract {

        private final InMemoryProposalRepository repository = new InMemoryProposalRepository();

        @Override
        protected ProposalRepository repository() {
            return repository;
        }
    }

    @Nested
    class Consents extends ConsentRepositoryContract {

        @Override
        protected ConsentRepository repository() {
            return new InMemoryConsentRepository();
        }
    }

    @Nested
    class ContactActivity extends ContactActivityRepositoryContract {

        @Override
        protected ContactActivityRepository repository() {
            return new InMemoryContactActivityRepository();
        }
    }

    @Nested
    class BusinessPauses extends BusinessPauseRepositoryContract {

        @Override
        protected BusinessPauseRepository repository() {
            return new InMemoryBusinessPauseRepository();
        }
    }

    @Nested
    class ExcludedContacts extends ExcludedContactRepositoryContract {

        @Override
        protected ExcludedContactRepository repository() {
            return new InMemoryExcludedContactRepository();
        }
    }

    @Nested
    class PendingQuestions extends PendingQuestionRepositoryContract {

        @Override
        protected PendingQuestionRepository repository() {
            return new InMemoryPendingQuestionRepository();
        }
    }

    @Nested
    class LearnedAnswers extends LearnedAnswerRepositoryContract {

        @Override
        protected LearnedAnswerRepository repository() {
            return new InMemoryLearnedAnswerRepository();
        }
    }

    @Nested
    class AccountDisconnections extends AccountDisconnectionRepositoryContract {

        @Override
        protected AccountDisconnectionRepository repository() {
            return new InMemoryAccountDisconnectionRepository();
        }
    }

    @Nested
    class DemoLinks extends DemoLinkRepositoryContract {

        @Override
        protected DemoLinkRepository repository() {
            return new InMemoryDemoLinkRepository();
        }
    }

    @Nested
    class DemoProfiles extends DemoProfileRepositoryContract {

        @Override
        protected DemoProfileRepository repository() {
            return new InMemoryDemoProfileRepository();
        }
    }
}
