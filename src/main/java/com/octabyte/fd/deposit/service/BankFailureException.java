package com.octabyte.fd.deposit.service;

import java.time.Duration;

/**
 * The bank could not give us an answer. The service guarantees no FD was opened by <i>this</i>
 * attempt in a way we lost track of: either the bank was never reached, or it said it is down,
 * or (for reads) it did not answer. Retrying with the same Idempotency-Key is always safe.
 */
public class BankFailureException extends RuntimeException {

    public enum Kind {
        /** Bank down, unreachable, too slow to read, or circuit open. Retry later. */
        UNAVAILABLE,
        /** Bank answered with something we do not understand. */
        BAD_RESPONSE
    }

    private final Kind kind;
    private final String transactionRef;
    private final Duration retryAfter;

    BankFailureException(Kind kind, String transactionRef, Duration retryAfter, Throwable cause) {
        super(kind.name(), cause, false, false);
        this.kind = kind;
        this.transactionRef = transactionRef;
        this.retryAfter = retryAfter;
    }

    public Kind kind() {
        return kind;
    }

    public String transactionRef() {
        return transactionRef;
    }

    /** Set when the circuit breaker is open; null otherwise. */
    public Duration retryAfter() {
        return retryAfter;
    }
}
