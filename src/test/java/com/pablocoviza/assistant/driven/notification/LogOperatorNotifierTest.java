package com.pablocoviza.assistant.driven.notification;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.OperatorNotice;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** El aviso del operador en el log: el prefijo AVISO_OPERADOR con el negocio (o -) y el tipo. */
class LogOperatorNotifierTest {

    private static final Business NORA = new Business(new BusinessId("estudio-nora"), "Estudio Nora", "1234567890",
            "instrucciones", "fallback");

    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(LogOperatorNotifier.class);

    @BeforeEach
    void setUp() {
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void escribeElNegocioElTipoYElTexto() {
        new LogOperatorNotifier().notify(OperatorNotice.agendaDown(NORA, "La agenda no responde"));

        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage())
                    .isEqualTo("AVISO_OPERADOR negocio=estudio-nora tipo=agenda_caida La agenda no responde");
        });
    }

    @Test
    void sinNegocioEscribeUnGuion() {
        new LogOperatorNotifier().notify(OperatorNotice.webChatBudget("Tope del día"));

        assertThat(appender.list).singleElement().extracting(ILoggingEvent::getFormattedMessage)
                .isEqualTo("AVISO_OPERADOR negocio=- tipo=tope_chat_web Tope del día");
    }
}
