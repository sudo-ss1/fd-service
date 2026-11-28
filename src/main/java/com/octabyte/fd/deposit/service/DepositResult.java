package com.octabyte.fd.deposit.service;

public record DepositResult(String transactionRef,
                            DepositStatus status,
                            String fdAccountNumber,
                            String reasonCode,
                            String maskedSourceAccount) {

    static DepositResult pending(String transactionRef, String maskedSourceAccount) {
        return new DepositResult(transactionRef, DepositStatus.PENDING, null, null, maskedSourceAccount);
    }
}
