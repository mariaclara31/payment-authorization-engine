package com.paymentengine.api.controller;

import com.paymentengine.api.dto.AmountRequest;
import com.paymentengine.api.dto.TransactionResponse;
import com.paymentengine.api.dto.TransferRequest;
import com.paymentengine.domain.model.Transaction;
import com.paymentengine.service.TransactionService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
public class TransactionController {

    private static final String IDEMPOTENCY_HEADER = "Idempotency-Key";
    private static final int MAX_KEY_LENGTH = 100;

    private final TransactionService transactionService;

    public TransactionController(TransactionService transactionService) {
        this.transactionService = transactionService;
    }

    @PostMapping("/accounts/{id}/deposits")
    public ResponseEntity<TransactionResponse> deposit(
            @PathVariable UUID id,
            @RequestHeader(IDEMPOTENCY_HEADER) String idempotencyKey,
            @Valid @RequestBody AmountRequest request) {

        String key = validatedKey(idempotencyKey);
        String hash = RequestFingerprint.of(
                "POST", "/accounts/" + id + "/deposits", RequestFingerprint.amount(request.amount()));

        Transaction transaction = transactionService.deposit(id, request.amount(), key, hash);
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(TransactionResponse.from(transaction));
    }

    @PostMapping("/accounts/{id}/withdrawals")
    public ResponseEntity<TransactionResponse> withdraw(
            @PathVariable UUID id,
            @RequestHeader(IDEMPOTENCY_HEADER) String idempotencyKey,
            @Valid @RequestBody AmountRequest request) {

        String key = validatedKey(idempotencyKey);
        String hash = RequestFingerprint.of(
                "POST", "/accounts/" + id + "/withdrawals", RequestFingerprint.amount(request.amount()));

        Transaction transaction = transactionService.withdraw(id, request.amount(), key, hash);
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(TransactionResponse.from(transaction));
    }

    @PostMapping("/transfers")
    public ResponseEntity<Void> transfer(
            @RequestHeader(IDEMPOTENCY_HEADER) String idempotencyKey,
            @Valid @RequestBody TransferRequest request) {

        String key = validatedKey(idempotencyKey);
        String hash = RequestFingerprint.of(
                "POST",
                "/transfers",
                request.sourceAccountId().toString(),
                request.targetAccountId().toString(),
                RequestFingerprint.amount(request.amount()));

        transactionService.transfer(
                request.sourceAccountId(),
                request.targetAccountId(),
                request.amount(),
                key,
                hash);
        return ResponseEntity.ok().build();
    }

    private static String validatedKey(String idempotencyKey) {
        if (idempotencyKey.isBlank() || idempotencyKey.length() > MAX_KEY_LENGTH) {
            throw new IllegalArgumentException(
                    IDEMPOTENCY_HEADER + " must have between 1 and " + MAX_KEY_LENGTH + " characters");
        }
        return idempotencyKey;
    }
}