package com.paymentengine.domain.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.PersistenceCreator;
import org.springframework.data.annotation.Transient;
import org.springframework.data.domain.Persistable;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

@Table("idempotency_keys")
public final class IdempotencyKey implements Persistable<String> {

    @Id
    @Column("IDEMPOTENCY_KEY")
    private final String id;
    private final String requestHash;
    private final UUID resultTransactionId;
    private final Instant createdAt;

    @Transient
    private final boolean isNew;

    public static IdempotencyKey record(String key, String requestHash, UUID resultTransactionId) {
        return new IdempotencyKey(key, requestHash, resultTransactionId, Instant.now().truncatedTo(ChronoUnit.MICROS), true);
    }

    @PersistenceCreator
    public IdempotencyKey(
            String id,
            String requestHash,
            UUID resultTransactionId,
            Instant createdAt
    ) {
        this(id, requestHash, resultTransactionId, createdAt, false);
    }

    private IdempotencyKey(
            String id,
            String requestHash,
            UUID resultTransactionId,
            Instant createdAt,
            boolean isNew
    ) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.requestHash = Objects.requireNonNull(requestHash, "requestHash must not be null");
        this.resultTransactionId = Objects.requireNonNull(resultTransactionId, "resultTransactionId must not be null");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        this.isNew = isNew;
    }

    @Override
    public String getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public UUID getResultTransactionId() {
        return resultTransactionId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}