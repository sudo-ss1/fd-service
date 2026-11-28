package com.octabyte.fd;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import com.octabyte.fd.deposit.support.TransactionRefGenerator;
import com.fasterxml.jackson.databind.JsonNode;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;

/** One test per row of the assignment's scenario table (rows 1-10; row 11 is in {@link NoAccountNumberInLogsTest}). */
class DepositScenariosTest extends ApiTestSupport {

    @Test
    @DisplayName("1. Valid request, amount 25000 -> 200 SUCCESS, FD number, masked account")
    void scenario1_success() {
        String key = newKey();

        ResponseEntity<JsonNode> response = createDeposit(key, body(25000));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode json = response.getBody();
        assertThat(json.get("transactionRef").asText())
                .isEqualTo(TransactionRefGenerator.generate(CLIENT_ID, key))
                .hasSize(20)
                .startsWith("FD");
        assertThat(json.get("status").asText()).isEqualTo("SUCCESS");
        assertThat(json.get("fdAccountNumber").asText()).matches("FD\\d{10}");
        assertThat(json.get("reasonCode").isNull()).isTrue();
        assertThat(json.get("maskedSourceAccount").asText()).isEqualTo(MASKED_ACCOUNT);
    }

    @Test
    @DisplayName("2. Same request again, same Idempotency-Key -> same SUCCESS; bank create not called again")
    void scenario2_retryReturnsSameResultWithoutSecondCreate() {
        String key = newKey();
        String ref = TransactionRefGenerator.generate(CLIENT_ID, key);

        ResponseEntity<JsonNode> first = createDeposit(key, body(25000));
        ResponseEntity<JsonNode> second = createDeposit(key, body(25000));

        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getBody()).isEqualTo(first.getBody());
        assertThat(bankLedger.createCallsFor(ref)).isEqualTo(1);
    }

    @Test
    @DisplayName("3. Amount 13 -> 200 FAILED INSUFFICIENT_FUNDS; retry with same key returns same result")
    void scenario3_businessRejectionIsStableOnRetry() {
        String key = newKey();
        String ref = TransactionRefGenerator.generate(CLIENT_ID, key);

        ResponseEntity<JsonNode> first = createDeposit(key, body(13));
        ResponseEntity<JsonNode> retry = createDeposit(key, body(13));

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(first.getBody().get("status").asText()).isEqualTo("FAILED");
        assertThat(first.getBody().get("reasonCode").asText()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(first.getBody().get("fdAccountNumber").isNull()).isTrue();
        assertThat(retry.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(retry.getBody()).isEqualTo(first.getBody());
        assertThat(bankLedger.createCallsFor(ref)).isEqualTo(1);
    }

    @Test
    @DisplayName("4. Amount 999 (slow bank) -> 202 PENDING with the transactionRef, after ~2s read timeout")
    void scenario4_slowBankGivesPending() {
        String key = newKey();
        String ref = TransactionRefGenerator.generate(CLIENT_ID, key);

        long start = System.nanoTime();
        ResponseEntity<JsonNode> response = createDeposit(key, body(999));
        Duration took = Duration.ofNanos(System.nanoTime() - start);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(response.getBody().get("status").asText()).isEqualTo("PENDING");
        assertThat(response.getBody().get("transactionRef").asText()).isEqualTo(ref);
        assertThat(response.getBody().get("fdAccountNumber").isNull()).isTrue();
        assertThat(response.getBody().get("maskedSourceAccount").asText()).isEqualTo(MASKED_ACCOUNT);
        assertThat(response.getHeaders().getLocation()).hasToString("/v1/deposits/" + ref);
        // We gave up at the 2s read timeout, not after the bank's 5s delay.
        assertThat(took).isGreaterThanOrEqualTo(Duration.ofMillis(1900)).isLessThan(Duration.ofMillis(4500));
        assertThat(bankLedger.createCallsFor(ref)).isEqualTo(1);
    }

    @Test
    @DisplayName("5. Retry of scenario 4 with same key -> 200 SUCCESS via status API; no second FD")
    void scenario5_retryAfterTimeoutFindsTheFd() {
        String key = newKey();
        String ref = TransactionRefGenerator.generate(CLIENT_ID, key);
        ResponseEntity<JsonNode> pending = createDeposit(key, body(999));
        assertThat(pending.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);

        ResponseEntity<JsonNode> retry = createDeposit(key, body(999));

        assertThat(retry.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(retry.getBody().get("status").asText()).isEqualTo("SUCCESS");
        assertThat(retry.getBody().get("transactionRef").asText()).isEqualTo(ref);
        assertThat(retry.getBody().get("fdAccountNumber").asText()).startsWith("FD");
        assertThat(retry.getBody().get("maskedSourceAccount").asText()).isEqualTo(MASKED_ACCOUNT);
        assertThat(bankLedger.createCallsFor(ref)).as("create called only by the first attempt").isEqualTo(1);
        assertThat(bankLedger.recordsFor(ref)).as("exactly one FD").isEqualTo(1);

        // The caller's status API sees the same FD.
        ResponseEntity<JsonNode> status = getDeposit(ref);
        assertThat(status.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(status.getBody().get("status").asText()).isEqualTo("SUCCESS");
        assertThat(status.getBody().get("fdAccountNumber")).isEqualTo(retry.getBody().get("fdAccountNumber"));
    }

    @Test
    @DisplayName("6. Amount 500 (bank down) -> 503 BANK_UNAVAILABLE, SOFT")
    void scenario6_bankDown() {
        String key = newKey();

        ResponseEntity<JsonNode> response = createDeposit(key, body(500));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        JsonNode json = response.getBody();
        assertThat(json.get("reasonCode").asText()).isEqualTo("BANK_UNAVAILABLE");
        assertThat(json.get("message").asText()).isEqualTo("Bank system is unavailable");
        assertThat(json.get("rejectType").asText()).isEqualTo("SOFT");
        assertThat(json.get("transactionRef").asText()).isEqualTo(TransactionRefGenerator.generate(CLIENT_ID, key));
        assertThat(json.get("errors")).isEmpty();
    }

    @Test
    @DisplayName("7. Bank down 5 times in a row -> next request answers 503 at once, without calling the bank")
    void scenario7_circuitBreakerOpens() {
        for (int i = 0; i < 5; i++) {
            assertThat(createDeposit(newKey(), body(500)).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        }
        assertThat(bankBreaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);

        long bankCallsBefore = bankLedger.totalCalls();
        long start = System.nanoTime();
        ResponseEntity<JsonNode> response = createDeposit(newKey(), body(25000));
        Duration took = Duration.ofNanos(System.nanoTime() - start);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody().get("reasonCode").asText()).isEqualTo("BANK_UNAVAILABLE");
        assertThat(response.getBody().get("rejectType").asText()).isEqualTo("SOFT");
        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("30");
        assertThat(bankLedger.totalCalls()).as("bank not called").isEqualTo(bankCallsBefore);
        assertThat(took).isLessThan(Duration.ofMillis(500));

        // Bonus 2: the state is visible on Actuator.
        ResponseEntity<JsonNode> actuator = http.getForEntity("/actuator/circuitbreakers", JsonNode.class);
        assertThat(actuator.getBody().at("/circuitBreakers/bank/state").asText()).isEqualTo("OPEN");
    }

    @Test
    @DisplayName("7b. A business rejection or a success does not count as a bank failure")
    void scenario7b_onlyRealFailuresCount() {
        for (int i = 0; i < 4; i++) {
            createDeposit(newKey(), body(500));
        }
        createDeposit(newKey(), body(13));   // bank is up: resets the run of failures
        createDeposit(newKey(), body(500));

        assertThat(bankBreaker().getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Nested
    @DisplayName("8. Invalid input -> 400, one error per field, HARD")
    class Scenario8 {

        @Test
        @DisplayName("tenureMonths: 3")
        void tenureTooShort() {
            Map<String, Object> body = new HashMap<>(body(25000));
            body.put("tenureMonths", 3);

            ResponseEntity<JsonNode> response = createDeposit(newKey(), body);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            JsonNode json = response.getBody();
            assertThat(json.get("reasonCode").asText()).isEqualTo("VALIDATION_FAILED");
            assertThat(json.get("rejectType").asText()).isEqualTo("HARD");
            assertThat(json.get("errors")).hasSize(1);
            assertThat(json.at("/errors/0/field").asText()).isEqualTo("tenureMonths");
            assertThat(json.at("/errors/0/message").asText()).isEqualTo("must be between 6 and 60");
        }

        @Test
        @DisplayName("every field wrong -> exactly one error for each field, bank never called")
        void everyFieldWrong() {
            long bankCallsBefore = bankLedger.totalCalls();
            Map<String, Object> body = new HashMap<>();
            body.put("customerRef", "  ");
            body.put("sourceAccount", "12ab");
            body.put("amount", 9);
            body.put("tenureMonths", 61);

            ResponseEntity<JsonNode> response = createDeposit(newKey(), body);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(response.getBody().get("errors")).extracting(e -> e.get("field").asText())
                    .containsExactly("customerRef", "sourceAccount", "amount", "tenureMonths");
            assertThat(response.getBody().at("/errors/2/message").asText()).isEqualTo("must be at least 10");
            assertThat(bankLedger.totalCalls()).isEqualTo(bankCallsBefore);
        }

        @Test
        @DisplayName("amount with a fractional part is rejected, not truncated")
        void fractionalAmount() {
            Map<String, Object> body = new HashMap<>(body(25000));
            body.put("amount", 25000.5);

            ResponseEntity<JsonNode> response = createDeposit(newKey(), body);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(response.getBody().at("/errors/0/field").asText()).isEqualTo("amount");
            assertThat(response.getBody().at("/errors/0/message").asText()).isEqualTo("must be a whole number");
        }

        @Test
        @DisplayName("wrong JSON type -> field error, value not echoed")
        void wrongType() {
            Map<String, Object> body = new HashMap<>(body(25000));
            body.put("tenureMonths", "twelve");

            ResponseEntity<JsonNode> response = createDeposit(newKey(), body);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(response.getBody().at("/errors/0/field").asText()).isEqualTo("tenureMonths");
            assertThat(response.getBody().toString()).doesNotContain("twelve");
        }
    }

    @Nested
    @DisplayName("9. Missing headers -> 400")
    class Scenario9 {

        @Test
        @DisplayName("missing Idempotency-Key")
        void missingIdempotencyKey() {
            ResponseEntity<JsonNode> response = createDeposit((String) null, body(25000));

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(response.getBody().get("rejectType").asText()).isEqualTo("HARD");
            assertThat(response.getBody().at("/errors/0/field").asText()).isEqualTo("Idempotency-Key");
        }

        @Test
        @DisplayName("missing X-Client-Id, together with a body error")
        void missingClientIdAndBodyError() {
            HttpHeaders headers = new HttpHeaders();
            headers.set("Idempotency-Key", newKey());
            Map<String, Object> body = new HashMap<>(body(25000));
            body.remove("customerRef");

            ResponseEntity<JsonNode> response = createDeposit(headers, body);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(response.getBody().get("errors")).extracting(e -> e.get("field").asText())
                    .containsExactly("X-Client-Id", "customerRef");
        }
    }

    @Nested
    @DisplayName("10. GET /v1/deposits/{ref} for an unknown ref -> 404")
    class Scenario10 {

        @Test
        @DisplayName("well-formed but unknown reference")
        void unknownRef() {
            String ref = TransactionRefGenerator.generate(CLIENT_ID, newKey());

            ResponseEntity<JsonNode> response = getDeposit(ref);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(response.getBody().get("reasonCode").asText()).isEqualTo("TRANSACTION_NOT_FOUND");
            assertThat(response.getBody().get("rejectType").asText()).isEqualTo("HARD");
            assertThat(response.getBody().get("transactionRef").asText()).isEqualTo(ref);
        }

        @Test
        @DisplayName("malformed reference -> 404 without calling the bank")
        void malformedRef() {
            long bankCallsBefore = bankLedger.totalCalls();

            ResponseEntity<JsonNode> response = getDeposit("not-a-ref");

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(bankLedger.totalCalls()).isEqualTo(bankCallsBefore);
        }

        @Test
        @DisplayName("known reference -> 200 with the bank's result")
        void knownRef() {
            String key = newKey();
            createDeposit(key, body(13));

            ResponseEntity<JsonNode> response = getDeposit(TransactionRefGenerator.generate(CLIENT_ID, key));

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(response.getBody().get("status").asText()).isEqualTo("FAILED");
            assertThat(response.getBody().get("reasonCode").asText()).isEqualTo("INSUFFICIENT_FUNDS");
        }
    }

    @Test
    @DisplayName("Different clients using the same Idempotency-Key get different deposits")
    void keysAreScopedPerClient() {
        String key = newKey();
        HttpHeaders other = new HttpHeaders();
        other.set("Idempotency-Key", key);
        other.set("X-Client-Id", "other-client");

        JsonNode mine = createDeposit(key, body(25000)).getBody();
        JsonNode theirs = createDeposit(other, body(25000)).getBody();

        assertThat(theirs.get("transactionRef")).isNotEqualTo(mine.get("transactionRef"));
        assertThat(theirs.get("fdAccountNumber")).isNotEqualTo(mine.get("fdAccountNumber"));
    }

    @Test
    @DisplayName("POST and GET return the same response shape; only maskedSourceAccount differs (null on GET)")
    void postAndGetHaveTheSameShape() {
        List<String> expectedFields = List.of(
                "transactionRef", "status", "fdAccountNumber", "reasonCode", "maskedSourceAccount");

        ResponseEntity<JsonNode> post = createDeposit(newKey(), body(25000));
        assertThat(post.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode created = post.getBody();

        ResponseEntity<JsonNode> get = getDeposit(created.get("transactionRef").asText());
        assertThat(get.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode fetched = get.getBody();

        assertThat(fieldNames(created)).containsExactlyElementsOf(expectedFields);
        assertThat(fieldNames(fetched)).containsExactlyElementsOf(expectedFields);

        for (String field : expectedFields) {
            if (!field.equals("maskedSourceAccount")) {
                assertThat(fetched.get(field)).as(field).isEqualTo(created.get(field));
            }
        }

        assertThat(fetched.has("maskedSourceAccount")).isTrue();
        assertThat(fetched.get("maskedSourceAccount").isNull()).isTrue();
    }

    private static List<String> fieldNames(JsonNode json) {
        List<String> names = new ArrayList<>();
        json.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
