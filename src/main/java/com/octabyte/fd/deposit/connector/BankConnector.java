package com.octabyte.fd.deposit.connector;

import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import com.octabyte.fd.deposit.connector.BankDtos.CreateFdRequest;
import com.octabyte.fd.deposit.connector.BankDtos.ErrorBody;
import com.octabyte.fd.deposit.connector.BankDtos.Transaction;
import com.octabyte.fd.deposit.connector.BankDtos.TransactionStatus;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;

/**
 * Wraps the bank's two APIs and turns every HTTP outcome into a clear Java result or exception.
 * <ul>
 *   <li>Both calls go through one circuit breaker ("bank").</li>
 *   <li>The status read is retried once, and only when we could not connect.</li>
 *   <li>The create is <b>never</b> retried here: it moves money.</li>
 * </ul>
 */
@Component
public class BankConnector {

    public static final String CIRCUIT_BREAKER = "bank";
    public static final String STATUS_READ_RETRY = "bankStatusRead";

    private static final String NOT_FOUND = "NOT_FOUND";
    private static final String DUPLICATE_TRANSACTION = "DUPLICATE_TRANSACTION";

    private final BankHttpClient client;
    private final ObjectMapper objectMapper;
    private final CircuitBreaker circuitBreaker;
    private final Retry statusReadRetry;

    public BankConnector(BankHttpClient client, ObjectMapper objectMapper,
                         CircuitBreakerRegistry circuitBreakers, RetryRegistry retries) {
        this.client = client;
        this.objectMapper = objectMapper;
        this.circuitBreaker = circuitBreakers.circuitBreaker(CIRCUIT_BREAKER);
        this.statusReadRetry = retries.retry(STATUS_READ_RETRY);
    }

    /**
     * Asks the bank what happened to a transaction.
     *
     * @return the bank's record, or empty if the bank has never processed this reference
     * @throws BankUnavailableException bank down or circuit open
     * @throws BankTimeoutException     no answer in time
     * @throws BankConnectionException  could not connect (after one retry)
     * @throws BankProtocolException    unexpected answer
     */
    public Optional<Transaction> findTransaction(String transactionRef) {
        Supplier<Transaction> guarded = Retry.decorateSupplier(statusReadRetry,
                CircuitBreaker.decorateSupplier(circuitBreaker,
                        () -> call(transactionRef, () -> client.getTransaction(transactionRef))));
        try {
            return Optional.of(guarded.get());
        } catch (BankTransactionNotFoundException notFound) {
            return Optional.empty();
        } catch (CallNotPermittedException open) {
            throw circuitOpen(transactionRef);
        }
    }

    /**
     * Asks the bank to open the FD. Called at most once per incoming request.
     *
     * @return the bank's answer (SUCCESS or FAILED)
     * @throws DuplicateTransactionException the bank already processed this reference
     * @throws BankTimeoutException          sent, but no answer in time: the FD may exist
     * @throws BankConnectionException       never reached the bank: nothing was opened
     * @throws BankUnavailableException      bank down or circuit open: nothing was opened
     * @throws BankProtocolException         unexpected answer
     */
    public Transaction createFd(CreateFdRequest request) {
        String transactionRef = request.transactionRef();
        Supplier<Transaction> guarded = CircuitBreaker.decorateSupplier(circuitBreaker,
                () -> call(transactionRef, () -> client.createFd(request)));
        try {
            return guarded.get();
        } catch (CallNotPermittedException open) {
            throw circuitOpen(transactionRef);
        }
    }

    private Transaction call(String transactionRef, Supplier<Transaction> httpCall) {
        Transaction transaction;
        try {
            transaction = httpCall.get();
        } catch (RestClientResponseException e) {
            throw translateStatus(transactionRef, e);
        } catch (ResourceAccessException e) {
            throw isConnectFailure(e)
                    ? new BankConnectionException(transactionRef, e)
                    : new BankTimeoutException(transactionRef, e);
        } catch (RestClientException e) {
            throw new BankProtocolException("Unreadable bank response", transactionRef, e);
        }
        return requireValid(transactionRef, transaction);
    }

    private BankException translateStatus(String transactionRef, RestClientResponseException e) {
        int status = e.getStatusCode().value();
        if (status >= 500) {
            return BankUnavailableException.serverError(transactionRef, status);
        }
        String code = errorCode(e);
        if (status == 404 && NOT_FOUND.equals(code)) {
            return new BankTransactionNotFoundException(transactionRef);
        }
        if (status == 409 && DUPLICATE_TRANSACTION.equals(code)) {
            return new DuplicateTransactionException(transactionRef);
        }
        // e.g. a 404 without the NOT_FOUND code means a wrong URL, not "no such transaction".
        // Treating it as "not found" could trigger a create, so it is an error instead.
        return new BankProtocolException("Unexpected bank answer HTTP " + status, transactionRef, null);
    }

    private String errorCode(RestClientResponseException e) {
        byte[] body = e.getResponseBodyAsByteArray();
        if (body.length == 0) {
            return null;
        }
        try {
            return objectMapper.readValue(body, ErrorBody.class).code();
        } catch (IOException unreadable) {
            return null;
        }
    }

    private static boolean isConnectFailure(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof ConnectException
                    || t instanceof HttpConnectTimeoutException
                    || t instanceof UnknownHostException
                    || t instanceof NoRouteToHostException) {
                return true;
            }
        }
        return false;
    }

    private static Transaction requireValid(String transactionRef, Transaction transaction) {
        if (transaction == null
                || transaction.status() == null
                || !Objects.equals(transactionRef, transaction.transactionRef())
                || (transaction.status() == TransactionStatus.SUCCESS && transaction.fdAccountNumber() == null)) {
            throw new BankProtocolException("Incomplete or mismatched bank response", transactionRef, null);
        }
        return transaction;
    }

    private BankUnavailableException circuitOpen(String transactionRef) {
        Duration wait = Duration.ofMillis(
                circuitBreaker.getCircuitBreakerConfig().getWaitIntervalFunctionInOpenState().apply(1));
        return BankUnavailableException.circuitOpen(transactionRef, wait);
    }
}
