package com.paymentengine.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TestAnnotationContractTest {

    @PostgresDataJdbcTest
    @Nested
    class RollbackTest {

        @Test
        @DisplayName("@PostgresDataJdbcTest runs each test inside a transaction")
        void runsInsideATransaction() {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
        }
    }

    @CommittingPostgresDataJdbcTest
    @Nested
    class CommittingTest {

        @Test
        @DisplayName("@CommittingPostgresDataJdbcTest runs each test without a transaction")
        void runsWithoutATransaction() {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        }
    }
}
