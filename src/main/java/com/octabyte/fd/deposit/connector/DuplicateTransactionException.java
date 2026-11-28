package com.octabyte.fd.deposit.connector;

/** The bank already processed this transactionRef (409 DUPLICATE_TRANSACTION). Nothing new was opened. */
public class DuplicateTransactionException extends BankException {

    DuplicateTransactionException(String transactionRef) {
        super("Bank already processed this transactionRef", transactionRef, null);
    }
}
