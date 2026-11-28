package com.octabyte.fd.deposit.connector;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

import com.octabyte.fd.deposit.connector.BankDtos.CreateFdRequest;
import com.octabyte.fd.deposit.connector.BankDtos.Transaction;

/** Declarative HTTP client for the bank, backed by Spring's RestClient (see {@link BankClientConfig}). */
@HttpExchange(accept = "application/json", contentType = "application/json")
public interface BankHttpClient {

    @PostExchange("/fd")
    Transaction createFd(@RequestBody CreateFdRequest request);

    @GetExchange("/transactions/{transactionRef}")
    Transaction getTransaction(@PathVariable String transactionRef);
}
