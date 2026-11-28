package com.octabyte.fd.deposit.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class TransactionRefGeneratorTest {

    @Test
    void isFdPlusFirst18HexCharsOfNameBasedUuid() {
        String expectedHex = UUID.nameUUIDFromBytes("novio:key-123".getBytes(StandardCharsets.UTF_8))
                .toString().replace("-", "").substring(0, 18);

        assertThat(TransactionRefGenerator.generate("novio", "key-123")).isEqualTo("FD" + expectedHex);
    }

    @Test
    void isExactly20CharactersAndWellFormed() {
        String ref = TransactionRefGenerator.generate("novio", "anything at all");

        assertThat(ref).hasSize(20).matches("FD[0-9a-f]{18}");
        assertThat(TransactionRefGenerator.isWellFormed(ref)).isTrue();
    }

    @Test
    void sameInputAlwaysGivesSameRef() {
        assertThat(TransactionRefGenerator.generate("novio", "k1"))
                .isEqualTo(TransactionRefGenerator.generate("novio", "k1"));
    }

    @Test
    void differentClientOrKeyGivesDifferentRef() {
        String ref = TransactionRefGenerator.generate("novio", "k1");

        assertThat(TransactionRefGenerator.generate("other", "k1")).isNotEqualTo(ref);
        assertThat(TransactionRefGenerator.generate("novio", "k2")).isNotEqualTo(ref);
    }

    @Test
    void rejectsMalformedRefs() {
        assertThat(TransactionRefGenerator.isWellFormed(null)).isFalse();
        assertThat(TransactionRefGenerator.isWellFormed("FD123")).isFalse();
        assertThat(TransactionRefGenerator.isWellFormed("501234567890")).isFalse();
        assertThat(TransactionRefGenerator.isWellFormed("FDZZZZZZZZZZZZZZZZZZ")).isFalse();
    }
}
