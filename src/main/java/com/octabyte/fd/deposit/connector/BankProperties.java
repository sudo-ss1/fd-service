package com.octabyte.fd.deposit.connector;

import java.net.URI;
import java.time.Duration;

import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * @param baseUrl        bank base URL, e.g. http://localhost:8080/fake-bank
 * @param connectTimeout how long to wait for a TCP connection
 * @param readTimeout    how long to wait for the bank's answer once the request is sent
 */
@Validated
@ConfigurationProperties("bank")
public record BankProperties(@NotNull URI baseUrl,
                             @DefaultValue("1s") Duration connectTimeout,
                             @DefaultValue("2s") Duration readTimeout) {
}
