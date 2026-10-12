package com.paymentengine.domain.exception;

public class IdempotencyKeyReuseException extends DomainException {

    public IdempotencyKeyReuseException(String message) {
        super(message);
    }
}