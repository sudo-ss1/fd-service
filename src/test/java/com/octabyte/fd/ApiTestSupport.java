package com.octabyte.fd;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.octabyte.fd.deposit.connector.BankConnector;
import com.octabyte.fd.fakebank.FakeBankLedger;
import com.fasterxml.jackson.databind.JsonNode;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;

/**
 * Starts the real application on a fixed free port, so the service calls the fake bank over
 * real HTTP (bank.base-url is derived from server.port).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
public abstract class ApiTestSupport {

    protected static final String CLIENT_ID = "novio";
    protected static final String ACCOUNT = "501234567890";
    protected static final String MASKED_ACCOUNT = "XXXXXXXX7890";

    private static final int PORT = freePort();

    @DynamicPropertySource
    static void serverPort(DynamicPropertyRegistry registry) {
        registry.add("server.port", () -> PORT);
    }

    @Autowired
    protected TestRestTemplate http;

    @Autowired
    protected FakeBankLedger bankLedger;

    @Autowired
    protected CircuitBreakerRegistry circuitBreakers;

    @BeforeEach
    void closeCircuit() {
        bankBreaker().reset();
    }

    protected CircuitBreaker bankBreaker() {
        return circuitBreakers.circuitBreaker(BankConnector.CIRCUIT_BREAKER);
    }

    protected static String newKey() {
        return UUID.randomUUID().toString();
    }

    protected static Map<String, Object> body(long amount) {
        return Map.of(
                "customerRef", "CUST-1001",
                "sourceAccount", ACCOUNT,
                "amount", amount,
                "tenureMonths", 12);
    }

    protected ResponseEntity<JsonNode> createDeposit(String idempotencyKey, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (idempotencyKey != null) {
            headers.set("Idempotency-Key", idempotencyKey);
        }
        headers.set("X-Client-Id", CLIENT_ID);
        return http.exchange("/v1/deposits", HttpMethod.POST, new HttpEntity<>(body, headers), JsonNode.class);
    }

    protected ResponseEntity<JsonNode> createDeposit(HttpHeaders headers, Object body) {
        headers.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange("/v1/deposits", HttpMethod.POST, new HttpEntity<>(body, headers), JsonNode.class);
    }

    protected ResponseEntity<JsonNode> getDeposit(String transactionRef) {
        return http.getForEntity("/v1/deposits/" + transactionRef, JsonNode.class);
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
