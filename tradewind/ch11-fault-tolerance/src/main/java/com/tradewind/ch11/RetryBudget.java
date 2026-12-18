package com.tradewind.ch11;

import java.util.function.Supplier;

/**
 * Retries are extra load aimed at a dependency that is already struggling. Three attempts per request
 * triples traffic exactly when the dependency can least afford it (a retry storm). A budget makes retries a
 * bounded FRACTION of real traffic: every request earns {@code ratio} tokens, every retry spends one.
 * Under a total outage retries are therefore capped at roughly ratio x requests, whatever the per-call limit.
 */
public final class RetryBudget {
    // Tokens are counted in millionths so that ten requests at ratio 0.1 earn EXACTLY one retry;
    // summing doubles would give 0.9999999999999999 and make the budget off by one.
    private static final long UNIT = 1_000_000L;
    private final long earnPerRequest;
    private final long maxTokens;
    private long tokens;
    private long requests;
    private long retries;

    public RetryBudget(double ratio, double maxTokens) {
        if (ratio < 0 || ratio > 1) throw new IllegalArgumentException("ratio must be within [0,1]");
        this.earnPerRequest = Math.round(ratio * UNIT);
        this.maxTokens = Math.round(maxTokens * UNIT);
    }

    public synchronized void recordRequest() {
        requests++;
        tokens = Math.min(maxTokens, tokens + earnPerRequest);
    }

    public synchronized boolean tryAcquireRetry() {
        if (tokens >= UNIT) {
            tokens -= UNIT;
            retries++;
            return true;
        }
        return false;
    }

    /** Runs {@code call}, retrying while attempts remain AND the budget allows. Rethrows the last failure. */
    public <T> T execute(Supplier<T> call, int maxAttempts) {
        recordRequest();
        RuntimeException last = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                return call.get();
            } catch (RuntimeException e) {
                last = e;
                if (attempt == maxAttempts || !tryAcquireRetry()) {
                    break; // out of attempts or out of budget: fail fast rather than pile on
                }
            }
        }
        throw last;
    }

    public synchronized long requests() { return requests; }

    public synchronized long retries() { return retries; }
}
