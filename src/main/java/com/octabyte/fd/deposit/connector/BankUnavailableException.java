package com.octabyte.fd.deposit.connector;

import java.time.Duration;

/**
 * The bank said it is down (5xx), or the circuit breaker is open and we did not call it.
 * The bank did not process the request.
 */
public class BankUnavailableException extends BankException {

    private final Duration retryAfter;

    BankUnavailableException(String message, String transactionRef, Duration retryAfter, Throwable cause) {
        super(message, transactionRef, cause);
        this.retryAfter = retryAfter;
    }

    static BankUnavailableException serverError(String transactionRef, int status) {
        return new BankUnavailableException("Bank answered HTTP " + status, transactionRef, null, null);
    }

    static BankUnavailableException circuitOpen(String transactionRef, Duration retryAfter) {
        return new BankUnavailableException("Circuit breaker is open; bank not called", transactionRef, retryAfter, null);
    }

    /** Hint for the caller when the circuit is open; null otherwise. */
    public Duration retryAfter() {
        return retryAfter;
    }
}
