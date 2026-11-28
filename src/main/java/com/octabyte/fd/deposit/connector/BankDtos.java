package com.octabyte.fd.deposit.connector;

/** The bank's wire format, as seen by this service. */
public final class BankDtos {

    private BankDtos() {
    }

    public record CreateFdRequest(String transactionRef,
                                  String customerRef,
                                  String sourceAccount,
                                  long amount,
                                  int tenureMonths) {

        /** Never print the full account number, even by accident. */
        @Override
        public String toString() {
            return "CreateFdRequest[transactionRef=" + transactionRef + ", amount=" + amount
                    + ", tenureMonths=" + tenureMonths + "]";
        }
    }

    public enum TransactionStatus { SUCCESS, FAILED }

    /** Body of both "create FD" and "check status". */
    public record Transaction(String transactionRef, TransactionStatus status, String fdAccountNumber, String reason) {
    }

    public record ErrorBody(String code) {
    }
}
