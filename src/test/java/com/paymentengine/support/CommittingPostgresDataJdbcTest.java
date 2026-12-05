package com.paymentengine.support;

import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * {@link PostgresDataJdbcTest} whose data is committed, for tests where other threads
 * need to see it.
 *
 * <p>Disables the test transaction, so nothing is rolled back. Because the PostgreSQL
 * container is shared by every test class, committed rows would otherwise leak into
 * the next tests, so every table is truncated after each test method.
 *
 * <p>Use this annotation alone, never next to {@code @PostgresDataJdbcTest} on the same
 * class. {@code @DataJdbcTest} carries its own {@code @Transactional}. Spring searches
 * the annotations declared on a class one at a time, in order, and each one's
 * meta-annotations by distance. On a class, whichever is declared first wins. Inside
 * this annotation, {@code NOT_SUPPORTED} is one level away and the one from
 * {@code @DataJdbcTest} three levels, so {@code NOT_SUPPORTED} always wins.
 * {@code TestAnnotationContractTest} guards this behaviour.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@PostgresDataJdbcTest
@Sql(scripts = "/db/truncate-all.sql", executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public @interface CommittingPostgresDataJdbcTest {
}
