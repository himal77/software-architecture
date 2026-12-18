package com.tradewind.ch03;

import java.time.Duration;
import java.util.Random;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Exponential backoff with FULL jitter: delay(n) = random(0, min(cap, base * 2^(n-1))).
 *
 * Why full jitter rather than "backoff + small random": when 10,000 clients fail together, a small jitter keeps them
 * in synchronized waves; spreading each retry uniformly over the whole window de-correlates them. The cap stops the
 * exponential growing to minutes. Only exceptions accepted by {@code retryable} are retried: retrying a business
 * rejection or an open circuit is wasted load at best and a double-charge at worst. The operation must be
 * idempotent (see Chapter 2's idempotency key) for the retry to be safe.
 */
public class RetryPolicy {
    private final int maxAttempts;
    private final Duration baseDelay;
    private final Duration maxDelay;
    private final Random random;
    private final Sleeper sleeper;
    private final Predicate<Throwable> retryable;
    private final RetryBudget budget;          // nullable: no budget means unlimited retries per call limit

    public RetryPolicy(int maxAttempts, Duration baseDelay, Duration maxDelay, Random random, Sleeper sleeper,
                       Predicate<Throwable> retryable, RetryBudget budget) {
        if (maxAttempts < 1) throw new IllegalArgumentException("maxAttempts must be >= 1");
        this.maxAttempts = maxAttempts;
        this.baseDelay = baseDelay;
        this.maxDelay = maxDelay;
        this.random = random;
        this.sleeper = sleeper;
        this.retryable = retryable;
        this.budget = budget;
    }

    /** Upper bound of the jitter window before attempt number {@code retryNumber} (1 = first retry). */
    public Duration backoffCeiling(int retryNumber) {
        long shifted = baseDelay.toMillis() << Math.min(retryNumber - 1, 30);   // clamp: avoid overflow on big n
        return Duration.ofMillis(Math.min(maxDelay.toMillis(), Math.max(shifted, 0)));
    }

    Duration delayFor(int retryNumber) {
        long ceiling = backoffCeiling(retryNumber).toMillis();
        return Duration.ofMillis((long) (random.nextDouble() * ceiling));
    }

    public <T> T execute(Supplier<T> operation, Deadline deadline) {
        if (budget != null) budget.recordRequest();
        RuntimeException last = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            if (attempt > 1) {
                Duration delay = delayFor(attempt - 1);
                // Do not sleep past the point where the caller has given up; and do not exceed the retry budget.
                if (delay.compareTo(deadline.remaining()) >= 0) throw last;
                if (budget != null && !budget.tryAcquireRetry()) throw last;
                sleeper.sleep(delay);
            }
            try {
                return operation.get();
            } catch (RuntimeException e) {
                if (!retryable.test(e)) throw e;
                last = e;
            }
        }
        throw last;
    }
}
