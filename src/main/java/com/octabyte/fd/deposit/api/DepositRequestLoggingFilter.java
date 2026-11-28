package com.octabyte.fd.deposit.api;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

/**
 * Exactly one log line per /v1 request: route, transactionRef, outcome, HTTP status, time taken.
 * <p>
 * It logs the route template (e.g. /v1/deposits/{transactionRef}), never the request body,
 * headers or raw query, so no account number can reach the logs from here.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class DepositRequestLoggingFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger("deposit.access");

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/v1/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long start = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } finally {
            long tookMs = (System.nanoTime() - start) / 1_000_000;
            Object route = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
            Object transactionRef = request.getAttribute(RequestLogContext.TRANSACTION_REF);
            Object outcome = request.getAttribute(RequestLogContext.OUTCOME);
            log.info("deposit_request method={} route={} transactionRef={} outcome={} httpStatus={} durationMs={}",
                    request.getMethod(),
                    route != null ? route : "unmatched",
                    transactionRef != null ? transactionRef : "-",
                    outcome != null ? outcome : "HTTP_" + response.getStatus(),
                    response.getStatus(),
                    tookMs);
        }
    }
}
