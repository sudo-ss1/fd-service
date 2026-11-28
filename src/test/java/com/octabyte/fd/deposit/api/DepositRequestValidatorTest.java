package com.octabyte.fd.deposit.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;

import jakarta.validation.Validation;
import jakarta.validation.Validator;

import org.junit.jupiter.api.Test;

import com.octabyte.fd.deposit.api.ApiDtos.CreateDepositRequest;
import com.octabyte.fd.deposit.api.ApiDtos.FieldError;
import com.octabyte.fd.deposit.config.DepositProperties;
import com.octabyte.fd.deposit.service.CreateDepositCommand;

class DepositRequestValidatorTest {

    private static final Validator BEAN_VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    private final DepositRequestValidator validator = new DepositRequestValidator(BEAN_VALIDATOR, new DepositProperties(10));

    private static CreateDepositRequest valid() {
        return new CreateDepositRequest("CUST-1001", "501234567890", new BigDecimal("25000"), 12);
    }

    @Test
    void acceptsValidRequest() {
        CreateDepositCommand command = validator.validate("key-1", "novio", valid());

        assertThat(command.amount()).isEqualTo(25000L);
        assertThat(command.tenureMonths()).isEqualTo(12);
    }

    @Test
    void acceptsBoundaries() {
        validator.validate("k", "novio", new CreateDepositRequest("C", "123456789", new BigDecimal("10"), 6));
        validator.validate("k", "novio", new CreateDepositRequest("C", "123456789012345678", new BigDecimal("10.00"), 60));
    }

    @Test
    void minimumAmountComesFromConfiguration() {
        DepositRequestValidator strict = new DepositRequestValidator(BEAN_VALIDATOR, new DepositProperties(1000));

        assertThat(errors(strict, "k", "novio", valid())).isEmpty();
        assertThat(errors(strict, "k", "novio",
                new CreateDepositRequest("C", "501234567890", new BigDecimal("999"), 12)))
                .containsExactly(new FieldError("amount", "must be at least 1000"));
    }

    @Test
    void sourceAccountMustBe9To18Digits() {
        assertThat(errors(validator, "k", "novio", new CreateDepositRequest("C", "12345678", BigDecimal.TEN, 12)))
                .containsExactly(new FieldError("sourceAccount", "must be 9 to 18 digits"));
        assertThat(errors(validator, "k", "novio",
                new CreateDepositRequest("C", "1234567890123456789", BigDecimal.TEN, 12)))
                .containsExactly(new FieldError("sourceAccount", "must be 9 to 18 digits"));
    }

    @Test
    void oneErrorPerFieldEvenWhenSeveralRulesFail() {
        // 70 spaces: blank AND too long, but only one error for customerRef.
        List<FieldError> errors = errors(validator, "k", "novio",
                new CreateDepositRequest(" ".repeat(70), null, null, null));

        assertThat(errors).extracting(FieldError::field)
                .containsExactly("customerRef", "sourceAccount", "amount", "tenureMonths");
    }

    @Test
    void headersAreRequiredAndChecked() {
        assertThat(errors(validator, null, null, valid())).extracting(FieldError::field)
                .containsExactly("Idempotency-Key", "X-Client-Id");
        assertThat(errors(validator, "k", "novio:evil", valid()))
                .extracting(FieldError::field).containsExactly("X-Client-Id");
        assertThat(errors(validator, "a".repeat(129), "novio", valid()))
                .extracting(FieldError::field).containsExactly("Idempotency-Key");
    }

    @Test
    void missingBody() {
        assertThat(errors(validator, "k", "novio", null)).containsExactly(new FieldError("body", "request body is required"));
    }

    private static List<FieldError> errors(DepositRequestValidator v, String key, String clientId,
                                           CreateDepositRequest body) {
        try {
            v.validate(key, clientId, body);
            return List.of();
        } catch (RequestValidationException e) {
            return e.errors();
        }
    }

    @Test
    void throwsValidationException() {
        assertThatThrownBy(() -> validator.validate(null, "novio", valid())).isInstanceOf(RequestValidationException.class);
    }
}
