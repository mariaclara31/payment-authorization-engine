package com.paymentengine.support;

import org.springframework.boot.data.jdbc.test.autoconfigure.DataJdbcTest;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * {@code @DataJdbcTest} running against the shared PostgreSQL container, with the
 * schema created by the Flyway migrations.
 *
 * <p>Each test runs inside a transaction that is rolled back at the end, so it leaves
 * no data behind. Tests that need to commit use {@link CommittingPostgresDataJdbcTest} instead.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@DataJdbcTest
@ImportTestcontainers(PostgresContainer.class)
public @interface PostgresDataJdbcTest {
}
