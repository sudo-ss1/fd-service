package com.octabyte.fd.deposit.service;

import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.stereotype.Service;

import com.octabyte.fd.deposit.connector.BankConnectionException;
import com.octabyte.fd.deposit.connector.BankConnector;
import com.octabyte.fd.deposit.connector.BankDtos.CreateFdRequest;
import com.octabyte.fd.deposit.connector.BankDtos.Transaction;
import com.octabyte.fd.deposit.connector.BankException;
import com.octabyte.fd.deposit.connector.BankTimeoutException;
import com.octabyte.fd.deposit.connector.BankUnavailableException;
import com.octabyte.fd.deposit.connector.DuplicateTransactionException;
import com.octabyte.fd.deposit.service.BankFailureException.Kind;
import com.octabyte.fd.deposit.support.AccountMasker;
import com.octabyte.fd.deposit.support.TransactionRefGenerator;

/**
 * Opens fixed deposits so that retries are always safe.
 * <p>
 * The service stores nothing. The bank's records are the only source of truth, and the
 * deterministic transactionRef is what ties a retry to the original attempt:
 * <ol>
 *   <li>Derive transactionRef from X-Client-Id + Idempotency-Key.</li>
 *   <li>Ask the bank's status API. If it knows the reference, return that result and stop.</li>
 *   <li>Otherwise call create exactly once.</li>
 *   <li>If create times out, answer PENDING: the FD may exist, and the next retry (or a GET) finds out.</li>
 * </ol>
 */
@Service
public class DepositService {

    private final BankConnector bank;

    public DepositService(BankConnector bank) {
        this.bank = bank;
    }

    public DepositResult createDeposit(CreateDepositCommand command) {
        String transactionRef = TransactionRefGenerator.generate(command.clientId(), command.idempotencyKey());
        String maskedAccount = AccountMasker.mask(command.sourceAccount());

        // Step 1: has the bank already seen this request (first attempt, or a retry)?
        Optional<Transaction> existing = guard(() -> bank.findTransaction(transactionRef));
        if (existing.isPresent()) {
            return toResult(existing.get(), maskedAccount);
        }

        // Step 2: not known to the bank, so create it. Never retried automatically.
        CreateFdRequest request = new CreateFdRequest(transactionRef, command.customerRef(),
                command.sourceAccount(), command.amount(), command.tenureMonths());
        try {
            return toResult(bank.createFd(request), maskedAccount);
        } catch (BankTimeoutException sentButNoAnswer) {
            // The bank may well have opened the FD. Do not guess: report PENDING.
            return DepositResult.pending(transactionRef, maskedAccount);
        } catch (DuplicateTransactionException raceLost) {
            // Another request with the same key got there between our status check and our create.
            return resultOfDuplicate(transactionRef, maskedAccount);
        } catch (BankException e) {
            throw toFailure(e);
        }
    }

    public DepositResult getDeposit(String transactionRef) {
        if (!TransactionRefGenerator.isWellFormed(transactionRef)) {
            // We never issue such a reference, so the bank cannot know it; do not forward junk to the bank.
            throw new DepositNotFoundException(transactionRef);
        }
        return guard(() -> bank.findTransaction(transactionRef))
                .map(transaction -> toResult(transaction, null))
                .orElseThrow(() -> new DepositNotFoundException(transactionRef));
    }

    private DepositResult resultOfDuplicate(String transactionRef, String maskedAccount) {
        try {
            return bank.findTransaction(transactionRef)
                    .map(transaction -> toResult(transaction, maskedAccount))
                    .orElseGet(() -> DepositResult.pending(transactionRef, maskedAccount));
        } catch (BankException e) {
            // The bank said it has the transaction; we just cannot read it right now.
            return DepositResult.pending(transactionRef, maskedAccount);
        }
    }

    private static DepositResult toResult(Transaction transaction, String maskedAccount) {
        return switch (transaction.status()) {
            case SUCCESS -> new DepositResult(transaction.transactionRef(), DepositStatus.SUCCESS,
                    transaction.fdAccountNumber(), null, maskedAccount);
            case FAILED -> new DepositResult(transaction.transactionRef(), DepositStatus.FAILED,
                    null, transaction.reason(), maskedAccount);
        };
    }

    private static <T> T guard(Supplier<T> bankCall) {
        try {
            return bankCall.get();
        } catch (BankException e) {
            throw toFailure(e);
        }
    }

    private static BankFailureException toFailure(BankException e) {
        if (e instanceof BankUnavailableException unavailable) {
            return new BankFailureException(Kind.UNAVAILABLE, e.transactionRef(), unavailable.retryAfter(), e);
        }
        if (e instanceof BankConnectionException || e instanceof BankTimeoutException) {
            // For a create, a timeout never reaches here (it becomes PENDING above). For a status read,
            // a timeout means we learned nothing and created nothing, so "try again later" is right.
            return new BankFailureException(Kind.UNAVAILABLE, e.transactionRef(), null, e);
        }
        // BankProtocolException, or a DuplicateTransactionException outside a create
        return new BankFailureException(Kind.BAD_RESPONSE, e.transactionRef(), null, e);
    }
}
