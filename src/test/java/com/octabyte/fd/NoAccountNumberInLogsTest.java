package com.octabyte.fd;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import com.octabyte.fd.deposit.support.TransactionRefGenerator;

/** Scenario 11: whatever happens, the logs never contain a full account number. */
@ExtendWith(OutputCaptureExtension.class)
class NoAccountNumberInLogsTest extends ApiTestSupport {

    private static final Pattern ACCESS_LINE = Pattern.compile(
            "deposit_request method=\\w+ route=\\S+ transactionRef=(\\S+) outcome=(\\S+) httpStatus=\\d{3} durationMs=\\d+");

    @Test
    @DisplayName("11. Logs contain no full account number, across every outcome")
    void noFullAccountNumberInLogs(CapturedOutput output) {
        String successKey = newKey();
        createDeposit(successKey, body(25000));          // SUCCESS
        createDeposit(successKey, body(25000));          // replay
        createDeposit(newKey(), body(13));               // FAILED
        createDeposit(newKey(), body(999));              // PENDING (timeout)
        createDeposit(newKey(), body(500));              // BANK_UNAVAILABLE
        Map<String, Object> invalid = new HashMap<>(body(25000));
        invalid.put("tenureMonths", 3);
        createDeposit(newKey(), invalid);                 // VALIDATION_FAILED
        Map<String, Object> badAccount = new HashMap<>(body(25000));
        badAccount.put("sourceAccount", "5012345678901234567890");
        createDeposit(newKey(), badAccount);              // VALIDATION_FAILED, over-long account
        getDeposit(ACCOUNT);                              // someone puts an account number in the path
        getDeposit(TransactionRefGenerator.generate(CLIENT_ID, successKey));

        String logs = output.getAll();
        assertThat(logs).doesNotContain(ACCOUNT);
        assertThat(logs).doesNotContain("5012345678901234567890");
        assertThat(logs).doesNotContain("CUST-1001");

        // One access line per request, each with transactionRef, outcome and time taken.
        Matcher lines = ACCESS_LINE.matcher(logs);
        int count = 0;
        StringBuilder outcomes = new StringBuilder();
        while (lines.find()) {
            count++;
            outcomes.append(lines.group(2)).append(' ');
        }
        assertThat(count).isEqualTo(9);
        assertThat(outcomes.toString()).contains("SUCCESS", "FAILED", "PENDING", "BANK_UNAVAILABLE",
                "VALIDATION_FAILED", "TRANSACTION_NOT_FOUND");
        assertThat(logs).contains("transactionRef=" + TransactionRefGenerator.generate(CLIENT_ID, successKey));
    }
}
