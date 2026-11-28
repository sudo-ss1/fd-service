package com.octabyte.fd.deposit.connector;

/**
 * Base of every failure the connector reports. Messages never contain request data
 * (no account numbers), so they are safe to log.
 */
public abstract class BankException extends RuntimeException {

    private final String transactionRef;

    protected BankException(String message, String transactionRef, Throwable cause) {
        super(message, cause, false, false);
        this.transactionRef = transactionRef;
    }

    public String transactionRef() {
        return transactionRef;
    }
}
