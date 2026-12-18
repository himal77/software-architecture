package com.tradewind.ch10;

/** Raised when the stream moved since the caller read it (optimistic concurrency). */
public class ConcurrencyException extends RuntimeException {
    private final long expected;
    private final long actual;

    public ConcurrencyException(String streamId, long expected, long actual) {
        super("stream " + streamId + ": expected version " + expected + " but is at " + actual);
        this.expected = expected;
        this.actual = actual;
    }

    public long expected() { return expected; }
    public long actual() { return actual; }
}
