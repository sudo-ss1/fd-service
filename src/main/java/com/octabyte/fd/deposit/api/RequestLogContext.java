package com.octabyte.fd.deposit.api;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Carries the two facts the access log needs (transactionRef, outcome) from the controller
 * or exception handler to {@link DepositRequestLoggingFilter}, via request attributes.
 */
final class RequestLogContext {

    static final String TRANSACTION_REF = RequestLogContext.class.getName() + ".transactionRef";
    static final String OUTCOME = RequestLogContext.class.getName() + ".outcome";

    private RequestLogContext() {
    }

    static void record(HttpServletRequest request, String transactionRef, String outcome) {
        if (transactionRef != null) {
            request.setAttribute(TRANSACTION_REF, transactionRef);
        }
        request.setAttribute(OUTCOME, outcome);
    }
}
