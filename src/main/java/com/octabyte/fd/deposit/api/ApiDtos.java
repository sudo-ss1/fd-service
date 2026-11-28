package com.octabyte.fd.deposit.api;

import java.math.BigDecimal;
import java.util.List;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import com.octabyte.fd.deposit.service.DepositResult;
import com.octabyte.fd.deposit.service.DepositStatus;

/** Public request/response shapes of /v1/deposits. */
public final class ApiDtos {

    private ApiDtos() {
    }

    /**
     * Amount is a BigDecimal on purpose: a long would let Jackson accept 25000.75 and silently
     * drop the paise. The "whole number, at least min" rule is checked in {@link DepositRequestValidator}
     * because the minimum comes from configuration.
     */
    public record CreateDepositRequest(
            @NotBlank(message = "is required")
            @Size(max = 64, message = "must be at most 64 characters")
            String customerRef,

            @NotNull(message = "is required")
            @Pattern(regexp = "\\d{9,18}", message = "must be 9 to 18 digits")
            String sourceAccount,

            @NotNull(message = "is required")
            BigDecimal amount,

            @NotNull(message = "is required")
            @Min(value = 6, message = "must be between 6 and 60")
            @Max(value = 60, message = "must be between 6 and 60")
            Integer tenureMonths) {

        /** Never print the full account number, even by accident. */
        @Override
        public String toString() {
            return "CreateDepositRequest[amount=" + amount + ", tenureMonths=" + tenureMonths + "]";
        }
    }

    public record DepositResponse(String transactionRef,
                                  DepositStatus status,
                                  String fdAccountNumber,
                                  String reasonCode,
                                  String maskedSourceAccount) {

        static DepositResponse from(DepositResult result) {
            return new DepositResponse(result.transactionRef(), result.status(), result.fdAccountNumber(),
                    result.reasonCode(), result.maskedSourceAccount());
        }
    }

    public enum RejectType {
        /** Trying again later can help (e.g. bank down). */
        SOFT,
        /** Trying again will not help (e.g. invalid input). */
        HARD
    }

    public record FieldError(String field, String message) {
    }

    public record ErrorResponse(String reasonCode,
                                String message,
                                RejectType rejectType,
                                String transactionRef,
                                List<FieldError> errors) {
    }
}
