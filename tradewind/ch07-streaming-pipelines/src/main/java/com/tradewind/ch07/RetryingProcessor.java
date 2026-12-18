package com.tradewind.ch07;

import java.util.function.Consumer;

/**
 * Runs a handler against a record with a bounded number of attempts; if every attempt fails the record goes
 * to the dead-letter queue and processing carries on.
 *
 * <p>Retrying forever is the classic way to stall a consumer group on one bad message, so the attempt limit
 * is mandatory. Production code would add backoff between attempts and distinguish transient errors
 * (retry) from permanent ones such as a malformed payload (dead-letter at once); the structure is the same.
 */
public final class RetryingProcessor<V> {
    public enum Outcome { PROCESSED, DEAD_LETTERED }

    private final Consumer<LogRecord<V>> handler;
    private final int maxAttempts;
    private final DeadLetterQueue<V> dlq;

    public RetryingProcessor(Consumer<LogRecord<V>> handler, int maxAttempts, DeadLetterQueue<V> dlq) {
        if (maxAttempts <= 0) throw new IllegalArgumentException("maxAttempts must be positive");
        this.handler = handler;
        this.maxAttempts = maxAttempts;
        this.dlq = dlq;
    }

    public Outcome process(LogRecord<V> record) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                handler.accept(record);
                return Outcome.PROCESSED;
            } catch (RuntimeException e) {
                last = e;
            }
        }
        dlq.add(record, last.getClass().getSimpleName() + ": " + last.getMessage(), maxAttempts);
        return Outcome.DEAD_LETTERED;
    }
}
