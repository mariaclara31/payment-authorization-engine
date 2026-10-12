package com.paymentengine.config;

import com.paymentengine.repository.AccountRepository;
import com.paymentengine.repository.IdempotencyKeyRepository;
import com.paymentengine.repository.TransactionRepository;
import com.paymentengine.service.TransactionService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration
public class BeanConfiguration {

    @Bean
    TransactionService transactionService(
            AccountRepository accountRepository,
            TransactionRepository transactionRepository,
            IdempotencyKeyRepository idempotencyKeyRepository,
            PlatformTransactionManager transactionManager
    ) {
        return new TransactionService(
                accountRepository,
                transactionRepository,
                idempotencyKeyRepository,
                transactionManager);
    }
}