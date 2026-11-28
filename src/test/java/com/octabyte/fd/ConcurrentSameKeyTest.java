package com.octabyte.fd;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import com.octabyte.fd.deposit.support.TransactionRefGenerator;
import com.fasterxml.jackson.databind.JsonNode;

/** Bonus 3 in practice: requests with the same key arriving together still open one FD. */
class ConcurrentSameKeyTest extends ApiTestSupport {

    @RepeatedTest(5)
    @DisplayName("Parallel requests with the same key -> one FD, every caller gets the same answer")
    void parallelRequestsWithSameKeyOpenOneFd() throws Exception {
        String key = newKey();
        String ref = TransactionRefGenerator.generate(CLIENT_ID, key);
        int callers = 6;
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(callers);
        try {
            List<CompletableFuture<ResponseEntity<JsonNode>>> calls = IntStream.range(0, callers)
                    .mapToObj(i -> CompletableFuture.supplyAsync(() -> {
                        await(start);
                        return createDeposit(key, body(25000));
                    }, pool))
                    .toList();
            start.countDown();

            List<ResponseEntity<JsonNode>> responses = calls.stream().map(CompletableFuture::join).toList();

            assertThat(bankLedger.recordsFor(ref)).isEqualTo(1);
            String fdNumber = responses.get(0).getBody().get("fdAccountNumber").asText();
            assertThat(responses).allSatisfy(r -> {
                assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
                assertThat(r.getBody().get("status").asText()).isEqualTo("SUCCESS");
                assertThat(r.getBody().get("fdAccountNumber").asText()).isEqualTo(fdNumber);
            });
        } finally {
            pool.shutdownNow();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
