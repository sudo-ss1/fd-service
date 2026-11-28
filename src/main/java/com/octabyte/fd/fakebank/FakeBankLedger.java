package com.octabyte.fd.fakebank;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import com.octabyte.fd.fakebank.FakeBankDtos.TransactionResponse;

/**
 * In-memory record of every transactionRef the fake bank has processed.
 * <p>
 * It also counts the calls it receives, so tests can prove things such as
 * "the create was not called again" or "the bank was not called at all".
 */
@Component
public class FakeBankLedger {

    private static final long FIRST_FD_NUMBER = 9_000_001_234L;

    private final Map<String, TransactionResponse> transactions = new ConcurrentHashMap<>();
    private final AtomicLong nextFdNumber = new AtomicLong(FIRST_FD_NUMBER);

    private final Map<String, AtomicInteger> createCalls = new ConcurrentHashMap<>();
    private final AtomicLong totalCalls = new AtomicLong();

    /**
     * Records the transaction atomically, only if the reference is new.
     *
     * @param factory builds the record; it is given a supplier that allocates the next FD account
     *                number, and should call it only for a SUCCESS so rejections don't use one up
     * @return the new record, or empty if the reference was already processed (duplicate)
     */
    Optional<TransactionResponse> recordIfAbsent(String transactionRef,
                                                 Function<Supplier<String>, TransactionResponse> factory) {
        AtomicBoolean created = new AtomicBoolean(false);
        TransactionResponse stored = transactions.computeIfAbsent(transactionRef, ref -> {
            created.set(true);
            return factory.apply(() -> "FD" + nextFdNumber.getAndIncrement());
        });
        return created.get() ? Optional.of(stored) : Optional.empty();
    }

    Optional<TransactionResponse> find(String transactionRef) {
        return Optional.ofNullable(transactions.get(transactionRef));
    }

    void countCreateCall(String transactionRef) {
        totalCalls.incrementAndGet();
        if (transactionRef != null) {
            createCalls.computeIfAbsent(transactionRef, ref -> new AtomicInteger()).incrementAndGet();
        }
    }

    void countStatusCall() {
        totalCalls.incrementAndGet();
    }

    /** How many create calls the bank received for this reference (including rejected duplicates). */
    public int createCallsFor(String transactionRef) {
        AtomicInteger count = createCalls.get(transactionRef);
        return count == null ? 0 : count.get();
    }

    /** How many times an FD was actually opened (or a FAILED result recorded) for this reference: 0 or 1. */
    public int recordsFor(String transactionRef) {
        return transactions.containsKey(transactionRef) ? 1 : 0;
    }

    /** Every call the bank received, create and status. */
    public long totalCalls() {
        return totalCalls.get();
    }
}
