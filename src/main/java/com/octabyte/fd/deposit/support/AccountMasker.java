package com.octabyte.fd.deposit.support;

/** Masks an account number to its last 4 digits, e.g. 501234567890 -> XXXXXXXX7890. */
public final class AccountMasker {

    private static final int VISIBLE_DIGITS = 4;

    private AccountMasker() {
    }

    public static String mask(String accountNumber) {
        if (accountNumber == null) {
            return null;
        }
        int length = accountNumber.length();
        if (length <= VISIBLE_DIGITS) {
            return "X".repeat(length);
        }
        return "X".repeat(length - VISIBLE_DIGITS) + accountNumber.substring(length - VISIBLE_DIGITS);
    }
}
