package com.tradewind.ch03;

/**
 * The failure vocabulary of the toolkit. The split matters: each policy must decide, per exception type,
 * whether a failure is the DOWNSTREAM's fault (retry / count towards the breaker) or ours or the caller's
 * (never retry: an "insufficient funds" answer will not change on attempt two).
 */
public final class Exceptions {
    private Exceptions() { }

    /** Downstream hiccup likely to pass: connection reset, 503, pool exhausted. Retryable and counted by the breaker. */
    public static class TransientException extends RuntimeException {
        public TransientException(String message) { super(message); }
    }

    /** The per-attempt timeout elapsed. Treated like a transient failure. */
    public static class CallTimeoutException extends RuntimeException {
        public CallTimeoutException(String message) { super(message); }
    }

    /** Fail-fast rejection by an open breaker. Never retried: retrying would defeat the breaker. */
    public static class CircuitOpenException extends RuntimeException {
        public CircuitOpenException(String name) { super("circuit open: " + name); }
    }

    public static class BulkheadFullException extends RuntimeException {
        public BulkheadFullException(String name) { super("bulkhead full: " + name); }
    }

    public static class RateLimitedException extends RuntimeException {
        public RateLimitedException() { super("rate limit exceeded"); }
    }

    public static class DeadlineExceededException extends RuntimeException {
        public DeadlineExceededException() { super("deadline exceeded"); }
    }
}
