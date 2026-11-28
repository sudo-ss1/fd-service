package com.octabyte.fd.deposit.connector;

/** The bank answered, but not in a way we understand (unexpected status or body). */
public class BankProtocolException extends BankException {

    BankProtocolException(String message, String transactionRef, Throwable cause) {
        super(message, transactionRef, cause);
    }
}
