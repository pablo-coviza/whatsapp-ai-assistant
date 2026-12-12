package com.pablocoviza.assistant.infrastructure.logging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class TraceContextTest {

    private static final String TRACE = "4bf92f3577b34da6a3ce929d0e0e4736";

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    @Test
    void leeTraceparent() {
        assertThat(TraceContext.parse("00-" + TRACE + "-00f067aa0ba902b7-01", null))
                .contains(new TraceContext.Ids(TRACE, "00f067aa0ba902b7"));
    }

    @Test
    void sinTraceparentValidoUsaLaCabeceraDeCloudRunYPasaElSpanAHex() {
        assertThat(TraceContext.parse("basura", TRACE.toUpperCase() + "/1;o=1"))
                .contains(new TraceContext.Ids(TRACE, "0000000000000001"));
        assertThat(TraceContext.parse(null, TRACE))
                .contains(new TraceContext.Ids(TRACE, null));
    }

    @Test
    void rechazaLoQueNoEsHexadecimalExactoOTrazasACero() {
        assertThat(TraceContext.parse("00-" + TRACE + "-00f067aa0ba902b7-01\n{\"severity\":\"ERROR\"}", null)).isEmpty();
        assertThat(TraceContext.parse(null, TRACE + "\"}")).isEmpty();
        assertThat(TraceContext.parse("00-" + "0".repeat(32) + "-00f067aa0ba902b7-01", "0".repeat(32))).isEmpty();
        assertThat(TraceContext.parse(null, null)).isEmpty();
    }

    @Test
    void laTareaCorreConElMdcDeQuienLaMandaYLoDejaComoEstaba() throws Exception {
        MDC.put(TraceContext.TRACE_ID, TRACE);
        Runnable task = TraceContext.propagate(() -> { });
        AtomicReference<String> seen = new AtomicReference<>();
        Runnable check = TraceContext.propagate(() -> seen.set(MDC.get(TraceContext.TRACE_ID)));
        MDC.clear();

        Thread thread = Thread.ofVirtual().start(() -> {
            MDC.put("otro", "valor");
            check.run();
            task.run();
            assertThat(MDC.get("otro")).isEqualTo("valor");
            assertThat(MDC.get(TraceContext.TRACE_ID)).isNull();
        });
        thread.join();

        assertThat(seen.get()).isEqualTo(TRACE);
    }
}
