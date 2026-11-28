package com.octabyte.fd.fakebank;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param slowDelay how long the "slow" trigger (amount 999) waits before answering, after recording the FD
 */
@ConfigurationProperties("fake-bank")
public record FakeBankProperties(@DefaultValue("5s") Duration slowDelay) {
}
