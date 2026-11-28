package com.octabyte.fd.deposit.service;

public class DepositNotFoundException extends RuntimeException {

    private final String transactionRef;

    public DepositNotFoundException(String transactionRef) {
        super("No deposit with this transactionRef", null, false, false);
        this.transactionRef = transactionRef;
    }

    public String transactionRef() {
        return transactionRef;
    }
}
