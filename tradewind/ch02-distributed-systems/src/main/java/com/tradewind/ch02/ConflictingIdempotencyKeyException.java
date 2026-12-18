package com.tradewind.ch02;

/** Same Idempotency-Key, different payload: a client bug, never silently "fixed" (Stripe answers HTTP 422). */
public class ConflictingIdempotencyKeyException extends RuntimeException {
    public ConflictingIdempotencyKeyException(String key) {
        super("idempotency key reused with a different payload: " + key);
    }
}
