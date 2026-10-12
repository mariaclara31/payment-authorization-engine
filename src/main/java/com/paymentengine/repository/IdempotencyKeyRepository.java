package com.paymentengine.repository;

import com.paymentengine.domain.model.IdempotencyKey;
import org.springframework.data.repository.CrudRepository;

public interface IdempotencyKeyRepository extends CrudRepository<IdempotencyKey, String> {
}