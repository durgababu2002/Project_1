package com.example.target_api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * Generates or propagates W3C traceparent and X-Trace-Id headers across
 * target-api -> inventory-api hops for distributed trace correlation.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceContextFilter extends OncePerRequestFilter {

    public static final String TRACE_ID_HEADER = "X-Trace-Id";
    public static final String TRACEPARENT_HEADER = "traceparent";
    private static final ThreadLocal<String> CURRENT_TRACE_ID = new ThreadLocal<>();

    public static String currentTraceId() {
        String id = CURRENT_TRACE_ID.get();
        return id != null ? id : UUID.randomUUID().toString().replace("-", "");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String traceId = request.getHeader(TRACE_ID_HEADER);
        String traceparent = request.getHeader(TRACEPARENT_HEADER);
        if ((traceId == null || traceId.isBlank()) && traceparent != null) {
            String[] parts = traceparent.split("-");
            if (parts.length >= 2 && parts[1].length() >= 16) {
                traceId = parts[1];
            }
        }
        if (traceId == null || traceId.isBlank()) {
            traceId = UUID.randomUUID().toString().replace("-", "");
        }
        CURRENT_TRACE_ID.set(traceId);
        response.setHeader(TRACE_ID_HEADER, traceId);
        response.setHeader("X-Service-Hop", "target-api");
        try {
            filterChain.doFilter(request, response);
        } finally {
            CURRENT_TRACE_ID.remove();
        }
    }
}
