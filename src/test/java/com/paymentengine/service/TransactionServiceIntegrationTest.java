package com.paymentengine.service;

import com.paymentengine.domain.exception.AccountNotFoundException;
import com.paymentengine.domain.exception.IdempotencyKeyReuseException;
import com.paymentengine.domain.exception.InsufficientBalanceException;
import com.paymentengine.domain.model.Account;
import com.paymentengine.domain.model.IdempotencyKey;
import com.paymentengine.domain.model.Transaction;
import com.paymentengine.domain.model.TransactionType;
import com.paymentengine.repository.AccountRepository;
import com.paymentengine.repository.IdempotencyKeyRepository;
import com.paymentengine.repository.TransactionRepository;
import com.paymentengine.support.PostgresDataJdbcTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@PostgresDataJdbcTest
class TransactionServiceIntegrationTest {

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private IdempotencyKeyRepository idempotencyKeyRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private TransactionService service;

    @BeforeEach
    void setUp() {
        service = new TransactionService(
                accountRepository, transactionRepository, idempotencyKeyRepository, transactionManager);
    }

    @Nested
    class AccountLifecycle {

        @Test
        @DisplayName("opened account is persisted and retrievable from the repository")
        void openedAccountIsPersisted() {
            Account account = service.openAccount("customer-1");

            assertTrue(accountRepository.findById(account.getId()).isPresent());
            assertBalance(account.getId(), "0.00");
        }
    }

    @Nested
    class DepositAndWithdraw {

        @Test
        @DisplayName("balance reflects a sequence of deposits and withdrawals")
        void balanceReflectsOperationSequence() {
            UUID id = openAccountWith("customer-1", "100.00");
            service.deposit(id, money("50.00"));
            service.withdraw(id, money("30.00"));

            assertBalance(id, "120.00");
        }

        @Test
        @DisplayName("withdrawing more than the balance leaves the persisted state unchanged")
        void insufficientWithdrawalDoesNotChangePersistedState() {
            UUID id = openAccountWith("customer-1", "40.00");

            assertThrows(InsufficientBalanceException.class,
                    () -> service.withdraw(id, money("100.00")));

            assertBalance(id, "40.00");
        }

        @Test
        @DisplayName("each deposit and withdrawal is persisted as its own transaction record")
        void eachOperationIsPersistedAsATransaction() {
            UUID id = openAccountWith("customer-1", "100.00");
            service.withdraw(id, money("30.00"));

            List<Transaction> transactions = transactionRepository.findByAccountId(id);

            assertEquals(2, transactions.size());
        }

        @Test
        @DisplayName("creation timestamp survives the round trip to the database unchanged")
        void createdAtRoundTripsUnchanged() {
            UUID id = openAccountWith("customer-1", "100.00");
            Transaction withdrawal = service.withdraw(id, money("30.00"));

            Transaction loaded = transactionRepository.findById(withdrawal.getId()).orElseThrow();

            assertEquals(withdrawal.getCreatedAt(), loaded.getCreatedAt());
        }
    }

    @Nested
    class Transfer {

        @Test
        @DisplayName("transfer moves funds and persists both accounts")
        void transferMovesFundsAndPersistsBothAccounts() {
            UUID source = openAccountWith("customer-source", "200.00");
            UUID target = openAccountWith("customer-target", "0");

            service.transfer(source, target, money("75.00"));

            assertBalance(source, "125.00");
            assertBalance(target, "75.00");
        }

        @Test
        @DisplayName("transfer persists a transaction record for both accounts")
        void transferPersistsTransactionsForBothAccounts() {
            UUID source = openAccountWith("customer-source", "200.00");
            UUID target = openAccountWith("customer-target", "0");

            service.transfer(source, target, money("75.00"));

            assertEquals(2, transactionRepository.findByAccountId(source).size());
            assertEquals(1, transactionRepository.findByAccountId(target).size());
        }

        @Test
        @DisplayName("failed transfer (insufficient funds) leaves both balances intact")
        void failedTransferLeavesBothBalancesIntact() {
            UUID source = openAccountWith("customer-source", "50.00");
            UUID target = openAccountWith("customer-target", "10.00");

            assertThrows(InsufficientBalanceException.class,
                    () -> service.transfer(source, target, money("500.00")));

            assertBalance(source, "50.00");
            assertBalance(target, "10.00");
        }

        @Test
        @DisplayName("transfer to a non-existent target leaves the source untouched")
        void transferToMissingTargetLeavesSourceUntouched() {
            UUID source = openAccountWith("customer-source", "100.00");
            UUID missingTarget = UUID.randomUUID();

            assertThrows(AccountNotFoundException.class,
                    () -> service.transfer(source, missingTarget, money("10.00")));

            assertBalance(source, "100.00");
        }
    }

    @Nested
    class FullScenario {

        @Test
        @DisplayName("realistic multi-account, multi-operation scenario settles to correct balances")
        void realisticScenarioSettlesCorrectly() {
            UUID alice = openAccountWith("alice", "1000.00");
            UUID bob   = openAccountWith("bob", "500.00");
            UUID carol = openAccountWith("carol", "0");

            service.transfer(alice, bob, money("200.00"));
            service.transfer(bob, carol, money("300.00"));
            service.withdraw(alice, money("100.00"));

            assertBalance(alice, "700.00");
            assertBalance(bob, "400.00");
            assertBalance(carol, "300.00");

            BigDecimal total = service.getBalance(alice)
                    .add(service.getBalance(bob))
                    .add(service.getBalance(carol));
            assertEquals(money("1400.00"), total);
        }
    }

    @Nested
    class Idempotency {

        @Test
        @DisplayName("replaying a deposit with the same key returns the same transaction and changes the balance once")
        void replayedDepositAppliesOnce() {
            UUID id = openAccountWith("customer-1", "0");

            Transaction first = service.deposit(id, money("100.00"), "key-1", "hash-1");
            Transaction second = service.deposit(id, money("100.00"), "key-1", "hash-1");

            assertEquals(first.getId(), second.getId());
            assertBalance(id, "100.00");
            assertEquals(1, transactionRepository.findByAccountId(id).size());

            Optional<IdempotencyKey> stored = idempotencyKeyRepository.findById("key-1");
            assertTrue(stored.isPresent());
            assertEquals("hash-1", stored.get().getRequestHash());
            assertEquals(first.getId(), stored.get().getResultTransactionId());
        }

        @Test
        @DisplayName("the same key with a different request hash is rejected and has no effect")
        void sameKeyWithDifferentRequestIsRejected() {
            UUID id = openAccountWith("customer-1", "0");
            service.deposit(id, money("100.00"), "key-1", "hash-1");

            assertThrows(IdempotencyKeyReuseException.class,
                    () -> service.deposit(id, money("500.00"), "key-1", "hash-2"));

            assertBalance(id, "100.00");
            assertEquals(1, transactionRepository.findByAccountId(id).size());
        }

        @Test
        @DisplayName("different keys apply independently")
        void differentKeysApplyIndependently() {
            UUID id = openAccountWith("customer-1", "0");

            service.deposit(id, money("100.00"), "key-1", "hash-1");
            service.deposit(id, money("100.00"), "key-2", "hash-1");

            assertBalance(id, "200.00");
            assertEquals(2, transactionRepository.findByAccountId(id).size());
        }

        @Test
        @DisplayName("a business failure does not consume the key, so the same key can be used again")
        void businessFailureDoesNotConsumeTheKey() {
            UUID id = openAccountWith("customer-1", "40.00");

            assertThrows(InsufficientBalanceException.class,
                    () -> service.withdraw(id, money("100.00"), "key-1", "hash-1"));
            assertTrue(idempotencyKeyRepository.findById("key-1").isEmpty());

            service.deposit(id, money("100.00"));
            Transaction retried = service.withdraw(id, money("100.00"), "key-1", "hash-1");

            assertEquals(TransactionType.WITHDRAWAL, retried.getType());
            assertBalance(id, "40.00");
            assertTrue(idempotencyKeyRepository.findById("key-1").isPresent());
        }

        @Test
        @DisplayName("replaying a transfer with the same key does not move money again")
        void replayedTransferMovesMoneyOnce() {
            UUID source = openAccountWith("customer-source", "200.00");
            UUID target = openAccountWith("customer-target", "0");

            service.transfer(source, target, money("75.00"), "key-1", "hash-1");
            service.transfer(source, target, money("75.00"), "key-1", "hash-1");

            assertBalance(source, "125.00");
            assertBalance(target, "75.00");
            assertEquals(2, transactionRepository.findByAccountId(source).size());
            assertEquals(1, transactionRepository.findByAccountId(target).size());
        }
    }

    private UUID openAccountWith(String customerId, String initialAmount) {
        Account account = service.openAccount(customerId);
        BigDecimal amount = money(initialAmount);
        if (amount.signum() > 0) {
            service.deposit(account.getId(), amount);
        }
        return account.getId();
    }

    private void assertBalance(UUID accountId, String expected) {
        assertEquals(money(expected), service.getBalance(accountId));
    }

    private static BigDecimal money(String value) {
        return new BigDecimal(value);
    }
}