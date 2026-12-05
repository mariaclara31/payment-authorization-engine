package com.paymentengine.support;

import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Single PostgreSQL container shared by every database test in the JVM.
 *
 * <p>The container is a static field, so it is created once and reused by all
 * Spring contexts that import it. Testcontainers removes it when the JVM exits.
 */
public interface PostgresContainer {

    @ServiceConnection
    PostgreSQLContainer POSTGRES = new PostgreSQLContainer(DockerImageName.parse("postgres:17-alpine"));
}
