package com.octabyte.fd.deposit.support;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AccountMaskerTest {

    @ParameterizedTest
    @CsvSource({
            "501234567890,       XXXXXXXX7890",
            "123456789,          XXXXX6789",
            "123456789012345678, XXXXXXXXXXXXXX5678",
            "1234,               XXXX",
            "12,                 XX"
    })
    void keepsOnlyLastFourDigits(String account, String expected) {
        assertThat(AccountMasker.mask(account)).isEqualTo(expected);
    }

    @Test
    void nullStaysNull() {
        assertThat(AccountMasker.mask(null)).isNull();
    }
}
