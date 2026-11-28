package com.octabyte.fd.deposit.connector;

/**
 * Could not connect to the bank (refused, connect timeout, unknown host).
 * The request never reached the bank, so nothing was processed.
 */
public class BankConnectionException extends BankException {

    BankConnectionException(String transactionRef, Throwable cause) {
        super("Could not connect to bank", transactionRef, cause);
    }
}
