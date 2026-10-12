package com.paymentengine.api.controller;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RequestFingerprintTest {

    @Test
    void amount_ignoresTrailingZeros() {
        String a = RequestFingerprint.amount(new BigDecimal("100.0"));
        String b = RequestFingerprint.amount(new BigDecimal("100.00"));
        String c = RequestFingerprint.amount(new BigDecimal("100"));

        assertEquals("100", a);
        assertEquals(a, b);
        assertEquals(a, c);
    }

    @Test
    void amount_keepsPlainNotationForWholeNumbers() {
        assertEquals("1000", RequestFingerprint.amount(new BigDecimal("1000")));
        assertEquals("0.5", RequestFingerprint.amount(new BigDecimal("0.50")));
    }

    @Test
    void of_isDeterministicAndProducesSha256Hex() {
        String first = RequestFingerprint.of("POST", "/transfers", "a", "b", "100");
        String second = RequestFingerprint.of("POST", "/transfers", "a", "b", "100");

        assertEquals(first, second);
        assertEquals(64, first.length());
        assertTrue(first.matches("[0-9a-f]{64}"));
    }

    @Test
    void of_changesWhenAmountChanges() {
        String fifty = RequestFingerprint.of("POST", "/accounts/x/withdrawals", "50");
        String fiveThousand = RequestFingerprint.of("POST", "/accounts/x/withdrawals", "5000");

        assertNotEquals(fifty, fiveThousand);
    }

    @Test
    void of_changesWhenPathChanges() {
        String deposit = RequestFingerprint.of("POST", "/accounts/x/deposits", "100");
        String withdrawal = RequestFingerprint.of("POST", "/accounts/x/withdrawals", "100");

        assertNotEquals(deposit, withdrawal);
    }

    @Test
    void of_changesWhenMethodChanges() {
        String post = RequestFingerprint.of("POST", "/accounts/x/deposits", "100");
        String put = RequestFingerprint.of("PUT", "/accounts/x/deposits", "100");

        assertNotEquals(post, put);
    }

    @Test
    void of_doesNotConfuseFieldBoundaries() {
        String first = RequestFingerprint.of("POST", "/x", "ab", "c");
        String second = RequestFingerprint.of("POST", "/x", "a", "bc");

        assertNotEquals(first, second);
    }
}