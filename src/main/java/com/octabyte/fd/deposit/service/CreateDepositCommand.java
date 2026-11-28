package com.octabyte.fd.deposit.service;

/** A validated create-deposit request. */
public record CreateDepositCommand(String clientId,
                                   String idempotencyKey,
                                   String customerRef,
                                   String sourceAccount,
                                   long amount,
                                   int tenureMonths) {

    /** Never print the full account number, even by accident. */
    @Override
    public String toString() {
        return "CreateDepositCommand[clientId=" + clientId + ", amount=" + amount
                + ", tenureMonths=" + tenureMonths + "]";
    }
}
