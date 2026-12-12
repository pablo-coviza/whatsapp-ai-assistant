package com.pablocoviza.assistant.infrastructure.logging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class TraceFilterAndExecutorTest {

    private static final String TRACE = "4bf92f3577b34da6a3ce929d0e0e4736";

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    @Test
    void elFiltroPoneLaTrazaDuranteLaPeticionYLaQuitaAlAcabar() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/webhook/whatsapp");
        request.addHeader("X-Cloud-Trace-Context", TRACE + "/1;o=1");
        AtomicReference<String> during = new AtomicReference<>();

        new TraceContextFilter().doFilter(request, new MockHttpServletResponse(),
                new MockFilterChain() {
                    @Override
                    public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                        during.set(MDC.get(TraceContext.TRACE_ID));
                    }
                });

        assertThat(during.get()).isEqualTo(TRACE);
        assertThat(MDC.get(TraceContext.TRACE_ID)).isNull();
    }

    @Test
    void elEjecutorRealLlevaLaTrazaAlHiloVirtual() throws Exception {
        ExecutorService executor = new MdcPropagatingExecutorService(Executors.newVirtualThreadPerTaskExecutor());
        MDC.put(TraceContext.TRACE_ID, TRACE);

        Future<String> seen = executor.submit(() -> MDC.get(TraceContext.TRACE_ID));

        assertThat(seen.get(5, TimeUnit.SECONDS)).isEqualTo(TRACE);
        executor.close();
        assertThat(executor.isTerminated()).isTrue();
    }
}
