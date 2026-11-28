package com.octabyte.fd.deposit.connector;

/**
 * The request was sent but no answer came back in time (read timeout, or the connection dropped
 * mid-call). <b>The bank may have processed it</b>: the outcome is unknown, never "failed".
 */
public class BankTimeoutException extends BankException {

    BankTimeoutException(String transactionRef, Throwable cause) {
        super("No answer from bank in time", transactionRef, cause);
    }
}
