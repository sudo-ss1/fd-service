package com.octabyte.fd.deposit.connector;

/**
 * The bank has no record of the transactionRef (404 NOT_FOUND).
 * <p>
 * Used only inside the connector so the circuit breaker can ignore it; callers see
 * {@code Optional.empty()} from {@link BankConnector#findTransaction(String)}.
 */
public class BankTransactionNotFoundException extends BankException {

    BankTransactionNotFoundException(String transactionRef) {
        super("Bank has no such transaction", transactionRef, null);
    }
}
