package com.pablocoviza.assistant.infrastructure.logging;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

/** Pone la traza de Cloud Run en el MDC durante la petición y la quita al acabar. */
public class TraceContextFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var ids = TraceContext.parse(request.getHeader("traceparent"), request.getHeader("X-Cloud-Trace-Context"));
        ids.ifPresent(i -> {
            MDC.put(TraceContext.TRACE_ID, i.traceId());
            if (i.spanId() != null) {
                MDC.put(TraceContext.SPAN_ID, i.spanId());
            }
        });
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(TraceContext.TRACE_ID);
            MDC.remove(TraceContext.SPAN_ID);
        }
    }
}
