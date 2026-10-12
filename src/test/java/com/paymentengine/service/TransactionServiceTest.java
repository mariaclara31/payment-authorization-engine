package com.paymentengine.service;

import com.paymentengine.domain.exception.AccountNotFoundException;
import com.paymentengine.domain.exception.IdempotencyKeyReuseException;
import com.paymentengine.domain.exception.InsufficientBalanceException;
import com.paymentengine.domain.model.Account;
import com.paymentengine.domain.model.IdempotencyKey;
import com.paymentengine.domain.model.Transaction;
import com.paymentengine.domain.model.TransactionStatus;
import com.paymentengine.domain.model.TransactionType;
import com.paymentengine.repository.AccountRepository;
import com.paymentengine.repository.IdempotencyKeyRepository;
import com.paymentengine.repository.TransactionRepository;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TransactionServiceTest {

    @Mock
    private AccountRepository accountRepository;

    @Mock
    private TransactionRepository transactionRepository;

    @Mock
    private IdempotencyKeyRepository idempotencyKeyRepository;

    @Mock
    private PlatformTransactionManager transactionManager;

    @InjectMocks
    private TransactionService transactionService;

    @Test
    void constructor_shouldRejectNullAccountRepository() {
        assertThrows(NullPointerException.class,
                () -> new TransactionService(null, transactionRepository, idempotencyKeyRepository, transactionManager));
    }

    @Test
    void constructor_shouldRejectNullTransactionRepository() {
        assertThrows(NullPointerException.class,
                () -> new TransactionService(accountRepository, null, idempotencyKeyRepository, transactionManager));
    }

    @Test
    void constructor_shouldRejectNullIdempotencyKeyRepository() {
        assertThrows(NullPointerException.class,
                () -> new TransactionService(accountRepository, transactionRepository, null, transactionManager));
    }

    @Test
    void constructor_shouldRejectNullTransactionManager() {
        assertThrows(NullPointerException.class,
                () -> new TransactionService(accountRepository, transactionRepository, idempotencyKeyRepository, null));
    }

    @Nested
    class OpenAccount {

        @Test
        void openAccount_shouldCreateAndPersistAccount() {
            when(accountRepository.save(any(Account.class)))
                    .thenAnswer(invocation -> invocation.getArgument(0));

            Account account = transactionService.openAccount("customer-1");

            assertEquals("customer-1", account.getCustomerId());
            assertEquals(BigDecimal.ZERO, account.getBalance());
            verify(accountRepository).save(account);
        }

        @Test
        void openAccount_shouldRejectNullCustomerId() {
            assertThrows(NullPointerException.class,
                    () -> transactionService.openAccount(null));
            verifyNoInteractions(accountRepository);
        }
    }

    @Nested
    class Deposit {

        @Test
        void deposit_shouldUpdateBalanceAndPersistAccountAndTransaction() {
            Account account = new Account("customer-1");
            when(accountRepository.findById(account.getId())).thenReturn(Optional.of(account));
            when(transactionRepository.save(any(Transaction.class)))
                    .thenAnswer(invocation -> invocation.getArgument(0));

            Transaction transaction = transactionService.deposit(account.getId(), new BigDecimal("100.00"));

            assertEquals(new BigDecimal("100.00"), account.getBalance());
            assertEquals(TransactionType.DEPOSIT, transaction.getType());
            verify(accountRepository).save(account);
            verify(transactionRepository).save(transaction);
        }

        @Test
        void deposit_shouldThrowWhenAccountNotFound() {
            UUID unknownId = UUID.randomUUID();
            when(accountRepository.findById(unknownId)).thenReturn(Optional.empty());

            assertThrows(AccountNotFoundException.class,
                    () -> transactionService.deposit(unknownId, new BigDecimal("100.00")));
            verify(accountRepository, never()).save(any());
            verifyNoInteractions(transactionRepository);
        }

        @Test
        void deposit_shouldRejectNullAccountId() {
            assertThrows(NullPointerException.class,
                    () -> transactionService.deposit(null, new BigDecimal("100.00")));
        }
    }

    @Nested
    class Withdraw {

        @Test
        void withdraw_shouldUpdateBalanceAndPersistAccountAndTransaction() {
            Account account = new Account("customer-1");
            account.deposit(new BigDecimal("100.00"));
            when(accountRepository.findById(account.getId())).thenReturn(Optional.of(account));
            when(transactionRepository.save(any(Transaction.class)))
                    .thenAnswer(invocation -> invocation.getArgument(0));

            Transaction transaction = transactionService.withdraw(account.getId(), new BigDecimal("30.00"));

            assertEquals(new BigDecimal("70.00"), account.getBalance());
            assertEquals(TransactionType.WITHDRAWAL, transaction.getType());
            verify(accountRepository).save(account);
            verify(transactionRepository).save(transaction);
        }

        @Test
        void withdraw_shouldThrowWhenBalanceInsufficient() {
            Account account = new Account("customer-1");
            account.deposit(new BigDecimal("20.00"));
            when(accountRepository.findById(account.getId())).thenReturn(Optional.of(account));

            assertThrows(InsufficientBalanceException.class,
                    () -> transactionService.withdraw(account.getId(), new BigDecimal("50.00")));
            verify(accountRepository, never()).save(any());
            verifyNoInteractions(transactionRepository);
        }

        @Test
        void withdraw_shouldThrowWhenAccountNotFound() {
            UUID unknownId = UUID.randomUUID();
            when(accountRepository.findById(unknownId)).thenReturn(Optional.empty());

            assertThrows(AccountNotFoundException.class,
                    () -> transactionService.withdraw(unknownId, new BigDecimal("10.00")));
        }
    }

    @Nested
    class Transfer {

        @Test
        void transfer_shouldMoveAmountBetweenAccountsAndPersistBothTransactions() {
            Account source = new Account("customer-source");
            source.deposit(new BigDecimal("200.00"));
            Account target = new Account("customer-target");

            when(accountRepository.findById(source.getId())).thenReturn(Optional.of(source));
            when(accountRepository.findById(target.getId())).thenReturn(Optional.of(target));
            when(transactionRepository.save(any(Transaction.class)))
                    .thenAnswer(invocation -> invocation.getArgument(0));

            transactionService.transfer(source.getId(), target.getId(), new BigDecimal("50.00"));

            assertEquals(new BigDecimal("150.00"), source.getBalance());
            assertEquals(new BigDecimal("50.00"), target.getBalance());
            verify(accountRepository).save(source);
            verify(accountRepository).save(target);
            verify(transactionRepository, times(2)).save(any(Transaction.class));
        }

        @Test
        void transfer_shouldNotModifyAnyAccountWhenBalanceInsufficient() {
            Account source = new Account("customer-source");
            source.deposit(new BigDecimal("30.00"));
            Account target = new Account("customer-target");

            when(accountRepository.findById(source.getId())).thenReturn(Optional.of(source));
            when(accountRepository.findById(target.getId())).thenReturn(Optional.of(target));

            assertThrows(InsufficientBalanceException.class,
                    () -> transactionService.transfer(source.getId(), target.getId(), new BigDecimal("100.00")));

            assertEquals(new BigDecimal("30.00"), source.getBalance());
            assertEquals(BigDecimal.ZERO, target.getBalance());
            verify(accountRepository, never()).save(any());
            verifyNoInteractions(transactionRepository);
        }

        @Test
        void transfer_shouldRejectTransferToSameAccount() {
            UUID accountId = UUID.randomUUID();

            assertThrows(IllegalArgumentException.class,
                    () -> transactionService.transfer(accountId, accountId, new BigDecimal("10.00")));
            verifyNoInteractions(accountRepository);
            verifyNoInteractions(transactionRepository);
        }

        @Test
        void transfer_shouldThrowWhenSourceAccountNotFound() {
            UUID sourceId = UUID.randomUUID();
            UUID targetId = UUID.randomUUID();
            when(accountRepository.findById(sourceId)).thenReturn(Optional.empty());

            assertThrows(AccountNotFoundException.class,
                    () -> transactionService.transfer(sourceId, targetId, new BigDecimal("10.00")));
            verify(accountRepository, never()).save(any());
        }

        @Test
        void transfer_shouldThrowWhenTargetAccountNotFound() {
            Account source = new Account("customer-source");
            source.deposit(new BigDecimal("100.00"));
            UUID targetId = UUID.randomUUID();

            when(accountRepository.findById(source.getId())).thenReturn(Optional.of(source));
            when(accountRepository.findById(targetId)).thenReturn(Optional.empty());

            assertThrows(AccountNotFoundException.class,
                    () -> transactionService.transfer(source.getId(), targetId, new BigDecimal("10.00")));
            verify(accountRepository, never()).save(any());
            assertEquals(new BigDecimal("100.00"), source.getBalance());
        }
    }

    @Nested
    class GetBalance {

        @Test
        void getBalance_shouldReturnCurrentBalance() {
            Account account = new Account("customer-1");
            account.deposit(new BigDecimal("75.00"));
            when(accountRepository.findById(account.getId())).thenReturn(Optional.of(account));

            assertEquals(new BigDecimal("75.00"), transactionService.getBalance(account.getId()));
        }

        @Test
        void getBalance_shouldThrowWhenAccountNotFound() {
            UUID unknownId = UUID.randomUUID();
            when(accountRepository.findById(unknownId)).thenReturn(Optional.empty());

            assertThrows(AccountNotFoundException.class,
                    () -> transactionService.getBalance(unknownId));
        }
    }

    @Nested
    class Idempotency {

        @Test
        void deposit_withNewKey_appliesOperationAndRecordsKey() {
            Account account = new Account("customer-1");
            when(accountRepository.findById(account.getId())).thenReturn(Optional.of(account));
            when(transactionRepository.save(any(Transaction.class)))
                    .thenAnswer(invocation -> invocation.getArgument(0));

            Transaction transaction = transactionService.deposit(
                    account.getId(), new BigDecimal("100.00"), "key-1", "hash-1");

            assertEquals(new BigDecimal("100.00"), account.getBalance());
            ArgumentCaptor<IdempotencyKey> captor = ArgumentCaptor.forClass(IdempotencyKey.class);
            verify(idempotencyKeyRepository).save(captor.capture());
            assertEquals("key-1", captor.getValue().getId());
            assertEquals("hash-1", captor.getValue().getRequestHash());
            assertEquals(transaction.getId(), captor.getValue().getResultTransactionId());
        }

        @Test
        void deposit_withKnownKeyAndSameHash_returnsStoredTransactionWithoutReapplying() {
            UUID accountId = UUID.randomUUID();
            Transaction stored = new Transaction(
                    accountId, new BigDecimal("100.00"), TransactionType.DEPOSIT, TransactionStatus.APPROVED);
            IdempotencyKey storedKey = new IdempotencyKey("key-1", "hash-1", stored.getId(), LocalDateTime.now());
            when(idempotencyKeyRepository.findById("key-1")).thenReturn(Optional.of(storedKey));
            when(transactionRepository.findById(stored.getId())).thenReturn(Optional.of(stored));

            Transaction result = transactionService.deposit(
                    accountId, new BigDecimal("100.00"), "key-1", "hash-1");

            assertSame(stored, result);
            verifyNoInteractions(accountRepository);
            verify(idempotencyKeyRepository, never()).save(any());
        }

        @Test
        void deposit_withKnownKeyAndDifferentHash_isRejected() {
            UUID accountId = UUID.randomUUID();
            IdempotencyKey storedKey = new IdempotencyKey("key-1", "hash-1", UUID.randomUUID(), LocalDateTime.now());
            when(idempotencyKeyRepository.findById("key-1")).thenReturn(Optional.of(storedKey));

            assertThrows(IdempotencyKeyReuseException.class,
                    () -> transactionService.deposit(accountId, new BigDecimal("100.00"), "key-1", "hash-2"));

            verifyNoInteractions(accountRepository);
            verifyNoInteractions(transactionRepository);
        }

        @Test
        void deposit_whenKeyIsRecordedConcurrently_retriesAndReplaysStoredResult() {
            Account account = new Account("customer-1");
            Transaction stored = new Transaction(
                    account.getId(), new BigDecimal("100.00"), TransactionType.DEPOSIT, TransactionStatus.APPROVED);
            IdempotencyKey storedKey = new IdempotencyKey("key-1", "hash-1", stored.getId(), LocalDateTime.now());

            when(idempotencyKeyRepository.findById("key-1"))
                    .thenReturn(Optional.empty(), Optional.of(storedKey));
            when(accountRepository.findById(account.getId())).thenReturn(Optional.of(account));
            when(transactionRepository.save(any(Transaction.class)))
                    .thenAnswer(invocation -> invocation.getArgument(0));
            when(idempotencyKeyRepository.save(any(IdempotencyKey.class)))
                    .thenThrow(new DuplicateKeyException("duplicate key"));
            when(transactionRepository.findById(stored.getId())).thenReturn(Optional.of(stored));

            Transaction result = transactionService.deposit(
                    account.getId(), new BigDecimal("100.00"), "key-1", "hash-1");

            assertSame(stored, result);
        }

        @Test
        void transfer_withKey_rejectsTransferToSameAccount() {
            UUID accountId = UUID.randomUUID();

            assertThrows(IllegalArgumentException.class,
                    () -> transactionService.transfer(
                            accountId, accountId, new BigDecimal("10.00"), "key-1", "hash-1"));

            verifyNoInteractions(accountRepository);
            verifyNoInteractions(transactionRepository);
            verifyNoInteractions(idempotencyKeyRepository);
        }

        @Test
        void transfer_withKnownKeyAndSameHash_doesNotTouchAccounts() {
            UUID sourceId = UUID.randomUUID();
            UUID targetId = UUID.randomUUID();
            Transaction storedWithdrawal = new Transaction(
                    sourceId, new BigDecimal("50.00"), TransactionType.WITHDRAWAL, TransactionStatus.APPROVED);
            IdempotencyKey storedKey = new IdempotencyKey(
                    "key-1", "hash-1", storedWithdrawal.getId(), LocalDateTime.now());
            when(idempotencyKeyRepository.findById("key-1")).thenReturn(Optional.of(storedKey));
            when(transactionRepository.findById(storedWithdrawal.getId())).thenReturn(Optional.of(storedWithdrawal));

            transactionService.transfer(sourceId, targetId, new BigDecimal("50.00"), "key-1", "hash-1");

            verifyNoInteractions(accountRepository);
            verify(idempotencyKeyRepository, never()).save(any());
        }

        @Test
        void transfer_withNewKey_recordsTheWithdrawalAsResult() {
            Account source = new Account("customer-source");
            source.deposit(new BigDecimal("200.00"));
            Account target = new Account("customer-target");

            when(accountRepository.findById(source.getId())).thenReturn(Optional.of(source));
            when(accountRepository.findById(target.getId())).thenReturn(Optional.of(target));
            when(transactionRepository.save(any(Transaction.class)))
                    .thenAnswer(invocation -> invocation.getArgument(0));

            transactionService.transfer(
                    source.getId(), target.getId(), new BigDecimal("50.00"), "key-1", "hash-1");

            ArgumentCaptor<Transaction> transactions = ArgumentCaptor.forClass(Transaction.class);
            verify(transactionRepository, times(2)).save(transactions.capture());
            Transaction withdrawal = transactions.getAllValues().stream()
                    .filter(t -> t.getType() == TransactionType.WITHDRAWAL)
                    .findFirst()
                    .orElseThrow();

            ArgumentCaptor<IdempotencyKey> keys = ArgumentCaptor.forClass(IdempotencyKey.class);
            verify(idempotencyKeyRepository).save(keys.capture());
            assertEquals(withdrawal.getId(), keys.getValue().getResultTransactionId());
            assertEquals(new BigDecimal("150.00"), source.getBalance());
            assertEquals(new BigDecimal("50.00"), target.getBalance());
        }
    }
}