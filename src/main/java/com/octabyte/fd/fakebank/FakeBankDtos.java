package com.octabyte.fd.fakebank;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Wire format of the fake bank. Kept separate from the service's own DTOs on purpose. */
final class FakeBankDtos {

    private FakeBankDtos() {
    }

    record CreateFdRequest(String transactionRef,
                           String customerRef,
                           String sourceAccount,
                           BigDecimal amount,
                           Integer tenureMonths) {

        /** Never print the full account number, even by accident. */
        @Override
        public String toString() {
            return "CreateFdRequest[transactionRef=" + transactionRef + ", amount=" + amount
                    + ", tenureMonths=" + tenureMonths + "]";
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record TransactionResponse(String transactionRef, String status, String fdAccountNumber, String reason) {
    }

    record ErrorResponse(String code) {
    }
}
