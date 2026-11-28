package com.octabyte.fd.deposit.service;

public enum DepositStatus {
    /** FD opened. */
    SUCCESS,
    /** Bank rejected it (e.g. INSUFFICIENT_FUNDS). Final. */
    FAILED,
    /** We do not know yet: the bank did not answer in time. Retry with the same key, or GET the status. */
    PENDING
}
