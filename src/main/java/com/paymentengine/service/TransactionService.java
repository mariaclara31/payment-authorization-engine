package com.paymentengine.service;

import com.paymentengine.domain.exception.AccountNotFoundException;
import com.paymentengine.domain.exception.IdempotencyKeyReuseException;
import com.paymentengine.domain.exception.InsufficientBalanceException;
import com.paymentengine.domain.model.Account;
import com.paymentengine.domain.model.IdempotencyKey;
import com.paymentengine.domain.model.Transaction;
import com.paymentengine.repository.AccountRepository;
import com.paymentengine.repository.IdempotencyKeyRepository;
import com.paymentengine.repository.TransactionRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

public class TransactionService {

    private static final int MAX_OPTIMISTIC_RETRIES = 20;

    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;
    private final IdempotencyKeyRepository idempotencyKeyRepository;
    private final TransactionTemplate transactionTemplate;

    public TransactionService(
            AccountRepository accountRepository,
            TransactionRepository transactionRepository,
            IdempotencyKeyRepository idempotencyKeyRepository,
            PlatformTransactionManager transactionManager
    ) {
        this.accountRepository = Objects.requireNonNull(accountRepository);
        this.transactionRepository = Objects.requireNonNull(transactionRepository);
        this.idempotencyKeyRepository = Objects.requireNonNull(idempotencyKeyRepository);
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager));
    }

    public Account openAccount(String customerId) {
        Objects.requireNonNull(customerId);
        return transactionTemplate.execute(status -> {
            Account account = new Account(customerId);
            Account saved = accountRepository.save(account);
            account.markAsPersisted();
            return saved;
        });
    }

    public Transaction deposit(UUID accountId, BigDecimal amount) {
        return executeInTransactionWithRetry(status -> applyDeposit(accountId, amount));
    }

    public Transaction deposit(UUID accountId, BigDecimal amount, String idempotencyKey, String requestHash) {
        return executeIdempotently(idempotencyKey, requestHash, () -> applyDeposit(accountId, amount));
    }

    public Transaction withdraw(UUID accountId, BigDecimal amount) {
        return executeInTransactionWithRetry(status -> applyWithdraw(accountId, amount));
    }

    public Transaction withdraw(UUID accountId, BigDecimal amount, String idempotencyKey, String requestHash) {
        return executeIdempotently(idempotencyKey, requestHash, () -> applyWithdraw(accountId, amount));
    }

    public void transfer(UUID sourceAccountId, UUID targetAccountId, BigDecimal amount) {
        validateTransferRequest(sourceAccountId, targetAccountId, amount);
        executeInTransactionWithRetry(status -> applyTransfer(sourceAccountId, targetAccountId, amount));
    }

    public void transfer(
            UUID sourceAccountId,
            UUID targetAccountId,
            BigDecimal amount,
            String idempotencyKey,
            String requestHash
    ) {
        validateTransferRequest(sourceAccountId, targetAccountId, amount);
        executeIdempotently(idempotencyKey, requestHash,
                () -> applyTransfer(sourceAccountId, targetAccountId, amount));
    }

    public BigDecimal getBalance(UUID accountId) {
        return requireAccount(accountId).getBalance();
    }

    private Transaction applyDeposit(UUID accountId, BigDecimal amount) {
        Account account = requireAccount(accountId);
        Transaction transaction = account.deposit(amount);
        accountRepository.save(account);
        return transactionRepository.save(transaction);
    }

    private Transaction applyWithdraw(UUID accountId, BigDecimal amount) {
        Account account = requireAccount(accountId);
        Transaction transaction = account.withdraw(amount);
        accountRepository.save(account);
        return transactionRepository.save(transaction);
    }

    private Transaction applyTransfer(UUID sourceAccountId, UUID targetAccountId, BigDecimal amount) {
        Account source = requireAccount(sourceAccountId);
        Account target = requireAccount(targetAccountId);

        if (source.getBalance().compareTo(amount) < 0) {
            throw new InsufficientBalanceException("Insufficient balance");
        }

        Transaction withdrawal = source.withdraw(amount);
        Transaction deposit = target.deposit(amount);

        accountRepository.save(source);
        accountRepository.save(target);
        Transaction savedWithdrawal = transactionRepository.save(withdrawal);
        transactionRepository.save(deposit);
        return savedWithdrawal;
    }

    private void validateTransferRequest(UUID sourceAccountId, UUID targetAccountId, BigDecimal amount) {
        Objects.requireNonNull(sourceAccountId);
        Objects.requireNonNull(targetAccountId);
        Objects.requireNonNull(amount);

        if (sourceAccountId.equals(targetAccountId)) {
            throw new IllegalArgumentException("Cannot transfer to the same account");
        }
    }

    private Transaction executeIdempotently(
            String idempotencyKey,
            String requestHash,
            Supplier<Transaction> operation
    ) {
        Objects.requireNonNull(idempotencyKey, "idempotencyKey must not be null");
        Objects.requireNonNull(requestHash, "requestHash must not be null");

        return executeInTransactionWithRetry(status -> {
            Optional<IdempotencyKey> existing = idempotencyKeyRepository.findById(idempotencyKey);
            if (existing.isPresent()) {
                return replay(existing.get(), requestHash);
            }

            Transaction result = operation.get();
            idempotencyKeyRepository.save(
                    IdempotencyKey.record(idempotencyKey, requestHash, result.getId()));
            return result;
        });
    }

    private Transaction replay(IdempotencyKey stored, String requestHash) {
        if (!stored.getRequestHash().equals(requestHash)) {
            throw new IdempotencyKeyReuseException(
                    "Idempotency-Key was already used with a different request");
        }
        return transactionRepository.findById(stored.getResultTransactionId())
                .orElseThrow(() -> new IllegalStateException(
                        "Stored result transaction not found: " + stored.getResultTransactionId()));
    }

    private Account requireAccount(UUID accountId) {
        Objects.requireNonNull(accountId);
        return accountRepository.findById(accountId)
                .orElseThrow(() -> AccountNotFoundException.forId(accountId));
    }

    private <T> T executeInTransactionWithRetry(TransactionCallback<T> action) {
        RuntimeException lastFailure = null;
        for (int attempt = 0; attempt < MAX_OPTIMISTIC_RETRIES; attempt++) {
            try {
                return transactionTemplate.execute(action);
            } catch (OptimisticLockingFailureException | DuplicateKeyException e) {
                lastFailure = e;
            }
        }
        throw lastFailure;
    }
}