package com.octabyte.fd.fakebank;

import java.math.BigDecimal;
import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.octabyte.fd.fakebank.FakeBankDtos.CreateFdRequest;
import com.octabyte.fd.fakebank.FakeBankDtos.ErrorResponse;
import com.octabyte.fd.fakebank.FakeBankDtos.TransactionResponse;

/**
 * A stand-in for the real bank. The deposit service only ever talks to it over HTTP.
 * <p>
 * Test triggers (by amount):
 * <ul>
 *   <li>13  - business rejection: 200 FAILED / INSUFFICIENT_FUNDS (recorded)</li>
 *   <li>500 - bank down: 503, nothing recorded</li>
 *   <li>999 - slow: records SUCCESS first, then waits before answering</li>
 * </ul>
 */
@RestController
@RequestMapping(path = "/fake-bank", produces = MediaType.APPLICATION_JSON_VALUE)
class FakeBankController {

    static final BigDecimal INSUFFICIENT_FUNDS_AMOUNT = BigDecimal.valueOf(13);
    static final BigDecimal BANK_DOWN_AMOUNT = BigDecimal.valueOf(500);
    static final BigDecimal SLOW_AMOUNT = BigDecimal.valueOf(999);

    private static final int TRANSACTION_REF_LENGTH = 20;

    private final FakeBankLedger ledger;
    private final FakeBankProperties properties;

    FakeBankController(FakeBankLedger ledger, FakeBankProperties properties) {
        this.ledger = ledger;
        this.properties = properties;
    }

    @PostMapping(path = "/fd", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Object> createFd(@RequestBody CreateFdRequest request) throws InterruptedException {
        ledger.countCreateCall(request.transactionRef());

        if (!isValid(request)) {
            return ResponseEntity.badRequest().body(new ErrorResponse("INVALID_REQUEST"));
        }
        if (is(request.amount(), BANK_DOWN_AMOUNT)) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new ErrorResponse("BANK_UNAVAILABLE"));
        }

        boolean rejected = is(request.amount(), INSUFFICIENT_FUNDS_AMOUNT);
        // Only a SUCCESS takes an FD account number; a rejection must not use one up.
        Optional<TransactionResponse> recorded = ledger.recordIfAbsent(request.transactionRef(), nextFdNumber -> rejected
                ? new TransactionResponse(request.transactionRef(), "FAILED", null, "INSUFFICIENT_FUNDS")
                : new TransactionResponse(request.transactionRef(), "SUCCESS", nextFdNumber.get(), null));

        if (recorded.isEmpty()) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new ErrorResponse("DUPLICATE_TRANSACTION"));
        }
        if (is(request.amount(), SLOW_AMOUNT)) {
            // The FD is already open; only the answer is late.
            Thread.sleep(properties.slowDelay().toMillis());
        }
        return ResponseEntity.ok(recorded.get());
    }

    @GetMapping("/transactions/{transactionRef}")
    ResponseEntity<Object> getTransaction(@PathVariable String transactionRef) {
        ledger.countStatusCall();
        return ledger.find(transactionRef)
                .<ResponseEntity<Object>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).body(new ErrorResponse("NOT_FOUND")));
    }

    private static boolean isValid(CreateFdRequest request) {
        return request.transactionRef() != null
                && request.transactionRef().length() == TRANSACTION_REF_LENGTH
                && request.amount() != null
                && request.sourceAccount() != null
                && request.tenureMonths() != null;
    }

    private static boolean is(BigDecimal amount, BigDecimal trigger) {
        return amount.compareTo(trigger) == 0;
    }
}
