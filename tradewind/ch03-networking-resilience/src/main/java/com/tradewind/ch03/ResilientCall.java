package com.tradewind.ch03;

import com.tradewind.ch03.Exceptions.CallTimeoutException;
import com.tradewind.ch03.Exceptions.RateLimitedException;
import com.tradewind.ch03.Exceptions.TransientException;

import java.time.Duration;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * The resilience stack used for every service-to-service call in Tradewind. Outermost first:
 *
 * <pre>
 *   Bulkhead -> RateLimiter -> CircuitBreaker -> Retry -> Timeout -> remote call
 * </pre>
 *
 * Why this order:
 *  1. Bulkhead first: it is the cheapest check and protects OUR threads. If it were inside the retry loop, a slow
 *     dependency would hold a permit through every attempt and backoff sleep.
 *  2. Rate limiter next: shed excess load before spending any breaker or downstream capacity on it.
 *  3. Circuit breaker OUTSIDE retry: the breaker sees one outcome per logical call. Retry absorbs transient blips
 *     (the breaker never notices them), and a persistent outage opens the breaker, after which the retry loop is
 *     skipped entirely: an open breaker must not be hammered by retries. The cost: retries are not individually
 *     counted by the breaker or the rate limiter, which is why the retry BUDGET exists.
 *  4. Timeout innermost: each attempt gets its own bound, shrunk to what the caller's Deadline still allows.
 *
 * The operation receives the timeout to apply (e.g. to an HTTP client's request timeout), so no thread is
 * interrupted from outside and the code stays deterministic.
 */
public class ResilientCall {

    /** Failure kinds that the downstream is responsible for: retried and counted by the breaker. */
    public static final Predicate<Throwable> DOWNSTREAM_FAILURE =
            e -> e instanceof TransientException || e instanceof CallTimeoutException;

    private final Bulkhead bulkhead;
    private final RateLimiter rateLimiter;
    private final CircuitBreaker breaker;
    private final RetryPolicy retry;
    private final Duration perAttemptTimeout;

    public ResilientCall(Bulkhead bulkhead, RateLimiter rateLimiter, CircuitBreaker breaker,
                         RetryPolicy retry, Duration perAttemptTimeout) {
        this.bulkhead = bulkhead;
        this.rateLimiter = rateLimiter;
        this.breaker = breaker;
        this.retry = retry;
        this.perAttemptTimeout = perAttemptTimeout;
    }

    public <T> T call(Deadline deadline, Function<Duration, T> operation) {
        return bulkhead.execute(() -> {
            if (!rateLimiter.tryAcquire()) throw new RateLimitedException();
            return breaker.call(() ->
                    retry.execute(() -> operation.apply(deadline.timeoutFor(perAttemptTimeout)), deadline));
        });
    }
}
