package com.octabyte.fd.deposit.api;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;

import org.springframework.stereotype.Component;

import com.octabyte.fd.deposit.api.ApiDtos.CreateDepositRequest;
import com.octabyte.fd.deposit.api.ApiDtos.FieldError;
import com.octabyte.fd.deposit.config.DepositProperties;
import com.octabyte.fd.deposit.service.CreateDepositCommand;

/**
 * Checks headers and body together, so the caller gets every problem in one 400,
 * with exactly one error per field.
 */
@Component
class DepositRequestValidator {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final String CLIENT_ID = "X-Client-Id";

    /** Visible ASCII only, so the key has one unambiguous byte form. */
    private static final Pattern IDEMPOTENCY_KEY_FORMAT =
            Pattern.compile("[\\x21-\\x7E]{1,128}");
    /**
     * No ':' allowed: the reference is built from clientId + ":" + key, so a ':' in the client id
     * would let ("a:b", "c") and ("a", "b:c") produce the same transactionRef.
     */
    private static final Pattern CLIENT_ID_FORMAT =
            Pattern.compile("[A-Za-z0-9._-]{1,64}");

    /** Errors are reported in this order: headers first, then body fields as they appear in the API. */
    private static final List<String> FIELD_ORDER = List.of(
            IDEMPOTENCY_KEY, CLIENT_ID, "body", "customerRef", "sourceAccount", "amount", "tenureMonths");
    private static final BigDecimal MAX_AMOUNT = BigDecimal.valueOf(Long.MAX_VALUE);

    private final Validator validator;
    private final DepositProperties properties;

    DepositRequestValidator(Validator validator, DepositProperties properties) {
        this.validator = validator;
        this.properties = properties;
    }

    CreateDepositCommand validate(String idempotencyKey, String clientId, CreateDepositRequest body) {
        Map<String, String> errors = new LinkedHashMap<>();

        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            errors.put(IDEMPOTENCY_KEY, "header is required");
        } else if (!IDEMPOTENCY_KEY_FORMAT.matcher(idempotencyKey).matches()) {
            errors.put(IDEMPOTENCY_KEY, "must be 1 to 128 visible ASCII characters");
        }
        if (clientId == null || clientId.isBlank()) {
            errors.put(CLIENT_ID, "header is required");
        } else if (!CLIENT_ID_FORMAT.matcher(clientId).matches()) {
            errors.put(CLIENT_ID, "must be 1 to 64 characters: letters, digits, '.', '_' or '-'");
        }

        if (body == null) {
            errors.put("body", "request body is required");
        } else {
            validator.validate(body).stream()
                    .sorted(Comparator.<ConstraintViolation<CreateDepositRequest>>comparingInt(
                                    v -> fieldIndex(v.getPropertyPath().toString()))
                            .thenComparing(ConstraintViolation::getMessage))
                    .forEach(v -> errors.putIfAbsent(v.getPropertyPath().toString(), v.getMessage()));
            if (!errors.containsKey("amount")) {
                checkAmount(body.amount(), errors);
            }
        }

        if (!errors.isEmpty()) {
            throw new RequestValidationException(errors.entrySet().stream()
                    .sorted(Comparator.comparingInt(e -> fieldIndex(e.getKey())))
                    .map(e -> new FieldError(e.getKey(), e.getValue()))
                    .toList());
        }
        return new CreateDepositCommand(clientId, idempotencyKey, body.customerRef(), body.sourceAccount(),
                body.amount().longValueExact(), body.tenureMonths());
    }

    private void checkAmount(BigDecimal amount, Map<String, String> errors) {
        if (amount.stripTrailingZeros().scale() > 0) {
            errors.put("amount", "must be a whole number");
        } else if (amount.compareTo(BigDecimal.valueOf(properties.minAmount())) < 0) {
            errors.put("amount", "must be at least " + properties.minAmount());
        } else if (amount.compareTo(MAX_AMOUNT) > 0) {
            errors.put("amount", "is too large");
        }
    }

    private static int fieldIndex(String field) {
        int index = FIELD_ORDER.indexOf(field);
        return index < 0 ? FIELD_ORDER.size() : index;
    }
}
