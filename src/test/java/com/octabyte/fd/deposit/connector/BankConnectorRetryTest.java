package com.octabyte.fd.deposit.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.ConnectException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;

import com.octabyte.fd.deposit.connector.BankDtos.CreateFdRequest;
import com.octabyte.fd.deposit.connector.BankDtos.Transaction;
import com.octabyte.fd.deposit.connector.BankDtos.TransactionStatus;
import com.octabyte.fd.deposit.service.BankFailureException;
import com.octabyte.fd.deposit.service.CreateDepositCommand;
import com.octabyte.fd.deposit.service.DepositResult;
import com.octabyte.fd.deposit.service.DepositService;
import com.octabyte.fd.deposit.service.DepositStatus;
import com.octabyte.fd.deposit.support.TransactionRefGenerator;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;

/**
 * Bonus 1: the status read is retried once on a connection failure; the create is never retried.
 * Uses the real Resilience4j configuration from application.properties, with the HTTP client mocked
 * so we can inject network failures precisely.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class BankConnectorRetryTest {

    private static final String REF = TransactionRefGenerator.generate("novio", "retry-test");
    private static final Transaction SUCCESS = new Transaction(REF, TransactionStatus.SUCCESS, "FD9000009999", null);
    private static final CreateFdRequest CREATE =
            new CreateFdRequest(REF, "CUST-1001", "501234567890", 25000, 12);

    @MockitoBean
    BankHttpClient client;

    @Autowired
    BankConnector connector;

    @Autowired
    DepositService depositService;

    @Autowired
    CircuitBreakerRegistry circuitBreakers;

    @BeforeEach
    void closeCircuit() {
        circuitBreakers.circuitBreaker(BankConnector.CIRCUIT_BREAKER).reset();
    }

    @Test
    @DisplayName("status read: one connection failure, then success -> retried once and succeeds")
    void statusReadIsRetriedOnceOnConnectionFailure() {
        when(client.getTransaction(REF)).thenThrow(connectionRefused()).thenReturn(SUCCESS);

        assertThat(connector.findTransaction(REF)).contains(SUCCESS);
        verify(client, times(2)).getTransaction(REF);
    }

    @Test
    @DisplayName("status read: connection keeps failing -> gives up after exactly one retry")
    void statusReadIsRetriedOnlyOnce() {
        when(client.getTransaction(REF)).thenThrow(connectionRefused());

        assertThatThrownBy(() -> connector.findTransaction(REF)).isInstanceOf(BankConnectionException.class);
        verify(client, times(2)).getTransaction(REF);
    }

    @Test
    @DisplayName("status read: a read timeout is not a connection failure -> not retried")
    void statusReadTimeoutIsNotRetried() {
        when(client.getTransaction(REF)).thenThrow(readTimeout());

        assertThatThrownBy(() -> connector.findTransaction(REF)).isInstanceOf(BankTimeoutException.class);
        verify(client, times(1)).getTransaction(REF);
    }

    @Test
    @DisplayName("create: connection failure -> never retried")
    void createIsNeverRetriedOnConnectionFailure() {
        when(client.createFd(any())).thenThrow(connectionRefused());

        assertThatThrownBy(() -> connector.createFd(CREATE)).isInstanceOf(BankConnectionException.class);
        verify(client, times(1)).createFd(any());
    }

    @Test
    @DisplayName("create: read timeout -> never retried, service answers PENDING")
    void createTimeoutIsNeverRetriedAndBecomesPending() {
        when(client.getTransaction(anyString())).thenThrow(notFound());
        when(client.createFd(any())).thenThrow(readTimeout());

        DepositResult result = depositService.createDeposit(
                new CreateDepositCommand("novio", "retry-test", "CUST-1001", "501234567890", 25000, 12));

        assertThat(result.status()).isEqualTo(DepositStatus.PENDING);
        assertThat(result.transactionRef()).isEqualTo(REF);
        verify(client, times(1)).createFd(any());
    }

    @Test
    @DisplayName("a 404 without the bank's NOT_FOUND code (e.g. wrong URL) is an error, never 'go ahead and create'")
    void plain404IsNotTreatedAsNotFound() {
        when(client.getTransaction(REF)).thenThrow(HttpClientErrorException.create(HttpStatus.NOT_FOUND,
                "Not Found", HttpHeaders.EMPTY, "<html>nope</html>".getBytes(StandardCharsets.UTF_8),
                StandardCharsets.UTF_8));

        assertThatThrownBy(() -> depositService.createDeposit(
                new CreateDepositCommand("novio", "retry-test", "CUST-1001", "501234567890", 25000, 12)))
                .isInstanceOf(BankFailureException.class);
        verify(client, never()).createFd(any());
    }

    private static ResourceAccessException connectionRefused() {
        return new ResourceAccessException("I/O error", new ConnectException("Connection refused"));
    }

    private static ResourceAccessException readTimeout() {
        return new ResourceAccessException("I/O error", new HttpTimeoutException("request timed out"));
    }

    /** The HTTP 404 the real client throws for an unknown reference. */
    private static HttpClientErrorException notFound() {
        return HttpClientErrorException.create(HttpStatus.NOT_FOUND, "Not Found", HttpHeaders.EMPTY,
                "{\"code\":\"NOT_FOUND\"}".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
    }
}
