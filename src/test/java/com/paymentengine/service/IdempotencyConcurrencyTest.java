package com.paymentengine.service;

import com.paymentengine.domain.model.Account;
import com.paymentengine.domain.model.IdempotencyKey;
import com.paymentengine.domain.model.Transaction;
import com.paymentengine.domain.model.TransactionType;
import com.paymentengine.repository.AccountRepository;
import com.paymentengine.repository.IdempotencyKeyRepository;
import com.paymentengine.repository.TransactionRepository;
import com.paymentengine.support.CommittingPostgresDataJdbcTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@CommittingPostgresDataJdbcTest
class IdempotencyConcurrencyTest {

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private IdempotencyKeyRepository idempotencyKeyRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    @DisplayName("concurrent requests with the same idempotency key apply the operation exactly once")
    void sameKeyAppliesTheOperationExactlyOnce() throws InterruptedException {
        TransactionService service = new TransactionService(
                accountRepository, transactionRepository, idempotencyKeyRepository, transactionManager);

        Account account = service.openAccount("idempotency-concurrency-customer");
        UUID accountId = account.getId();

        int threadCount = 10;
        BigDecimal amount = new BigDecimal("100.00");
        String key = "concurrent-key";
        String hash = "concurrent-hash";

        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch readyLatch = new CountDownLatch(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threadCount);

        Set<UUID> returnedIds = ConcurrentHashMap.newKeySet();
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger conflictCount = new AtomicInteger(0);
        AtomicInteger unexpectedCount = new AtomicInteger(0);
        Queue<Throwable> unexpectedErrors = new ConcurrentLinkedQueue<>();

        for (int i = 0; i < threadCount; i++) {
            executor.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await();
                    Transaction result = service.deposit(accountId, amount, key, hash);
                    returnedIds.add(result.getId());
                    successCount.incrementAndGet();
                } catch (OptimisticLockingFailureException e) {
                    conflictCount.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (RuntimeException e) {
                    unexpectedCount.incrementAndGet();
                    unexpectedErrors.add(e);
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        readyLatch.await();
        startLatch.countDown();
        boolean completed = doneLatch.await(15, TimeUnit.SECONDS);
        executor.shutdown();

        BigDecimal finalBalance = service.getBalance(accountId);
        long depositRecords = transactionRepository.findByAccountId(accountId).stream()
                .filter(t -> t.getType() == TransactionType.DEPOSIT)
                .count();
        String summary = "success=" + successCount.get()
                + ", conflict=" + conflictCount.get()
                + ", unexpected=" + unexpectedCount.get()
                + ", firstUnexpected=" + describe(unexpectedErrors.peek())
                + ", distinctResults=" + returnedIds.size()
                + ", depositRecords=" + depositRecords
                + ", finalBalance=" + finalBalance;

        assertTrue(completed, "all threads should finish within the timeout. " + summary);
        assertEquals(0, unexpectedCount.get(),
                "no thread should fail with an unexpected exception type. " + summary);
        assertEquals(threadCount, successCount.get(),
                "every request with the key should get a result, the first by applying and the rest by replay. " + summary);
        assertEquals(1, returnedIds.size(),
                "all requests must return the same transaction. " + summary);
        assertEquals(1L, depositRecords,
                "the deposit must have been applied exactly once. " + summary);
        assertEquals(amount, finalBalance, summary);

        Optional<IdempotencyKey> stored = idempotencyKeyRepository.findById(key);
        assertTrue(stored.isPresent(), "the key must be recorded. " + summary);
        assertEquals(returnedIds.iterator().next(), stored.get().getResultTransactionId(),
                "the recorded key must point to the returned transaction. " + summary);
    }

    private static String describe(Throwable error) {
        return error == null ? "none" : error.getClass().getSimpleName() + ": " + error.getMessage();
    }
}
