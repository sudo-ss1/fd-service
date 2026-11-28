package com.octabyte.fd.deposit.api;

import java.net.URI;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.octabyte.fd.deposit.api.ApiDtos.CreateDepositRequest;
import com.octabyte.fd.deposit.api.ApiDtos.DepositResponse;
import com.octabyte.fd.deposit.service.CreateDepositCommand;
import com.octabyte.fd.deposit.service.DepositResult;
import com.octabyte.fd.deposit.service.DepositService;
import com.octabyte.fd.deposit.service.DepositStatus;

@RestController
@RequestMapping(path = "/v1/deposits", produces = MediaType.APPLICATION_JSON_VALUE)
class DepositController {

    private final DepositService depositService;
    private final DepositRequestValidator validator;

    DepositController(DepositService depositService, DepositRequestValidator validator) {
        this.depositService = depositService;
        this.validator = validator;
    }

    /**
     * 200 SUCCESS / 200 FAILED when the bank answered; 202 PENDING when it did not answer in time.
     * Headers are optional at the binding level so that missing headers are reported together
     * with body errors, in the standard error shape.
     */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<DepositResponse> createDeposit(
            @RequestHeader(name = DepositRequestValidator.IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestHeader(name = DepositRequestValidator.CLIENT_ID, required = false) String clientId,
            @RequestBody(required = false) CreateDepositRequest body,
            HttpServletRequest request) {

        CreateDepositCommand command = validator.validate(idempotencyKey, clientId, body);
        DepositResult result = depositService.createDeposit(command);
        RequestLogContext.record(request, result.transactionRef(), result.status().name());

        if (result.status() == DepositStatus.PENDING) {
            return ResponseEntity.accepted()
                    .location(URI.create("/v1/deposits/" + result.transactionRef()))
                    .body(DepositResponse.from(result));
        }
        return ResponseEntity.ok(DepositResponse.from(result));
    }

    @GetMapping("/{transactionRef}")
    ResponseEntity<DepositResponse> getDeposit(@PathVariable String transactionRef, HttpServletRequest request) {
        DepositResult result = depositService.getDeposit(transactionRef);
        RequestLogContext.record(request, result.transactionRef(), result.status().name());
        return ResponseEntity.ok(DepositResponse.from(result));
    }
}
