package com.octabyte.fd.deposit.config;

import jakarta.validation.constraints.Positive;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * @param minAmount smallest deposit amount accepted (whole currency units)
 */
@Validated
@ConfigurationProperties("deposit")
public record DepositProperties(@DefaultValue("10") @Positive long minAmount) {
}
