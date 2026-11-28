package com.octabyte.fd.deposit.support;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Builds the bank's 20-character transactionRef from the caller and its Idempotency-Key.
 * <p>
 * Same (clientId, idempotencyKey) always gives the same reference, which is what makes
 * retries safe without this service storing anything:
 * {@code "FD" + first 18 hex chars of UUIDv3(clientId + ":" + idempotencyKey)}.
 */
public final class TransactionRefGenerator {

    public static final int LENGTH = 20;
    private static final String PREFIX = "FD";
    private static final int HEX_CHARS = LENGTH - PREFIX.length();

    private TransactionRefGenerator() {
    }

    public static String generate(String clientId, String idempotencyKey) {
        String name = clientId + ":" + idempotencyKey;
        UUID uuid = UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
        return PREFIX + uuid.toString().replace("-", "").substring(0, HEX_CHARS);
    }

    /** True if the value has the shape this service generates (cheap pre-check before calling the bank). */
    public static boolean isWellFormed(String transactionRef) {
        return transactionRef != null && transactionRef.matches("FD[0-9a-f]{18}");
    }
}
