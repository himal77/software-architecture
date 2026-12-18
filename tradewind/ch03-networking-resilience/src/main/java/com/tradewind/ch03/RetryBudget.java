package com.tradewind.ch03;

/**
 * Caps retries as a fraction of ordinary traffic (the gRPC / Finagle "retry budget"). Per-call limits ("max 3
 * attempts") do not stop a retry storm: when a dependency is down, every caller retries 3 times and the
 * dependency receives 4x its normal load exactly when it can least cope. With a 10% budget the extra load is
 * bounded at roughly +10% no matter how many calls fail.
 *
 * Integer "units" instead of doubles: 10 requests at 0.1 tokens each must equal exactly one retry.
 */
public class RetryBudget {
    private static final int COST_OF_RETRY = 100;

    private final int depositPerRequest;
    private final int maxTokens;
    private int tokens;

    /** @param retryPercent each request earns this percent of one retry (10 => one retry per 10 requests) */
    public RetryBudget(int retryPercent, int maxRetriesBanked) {
        this.depositPerRequest = retryPercent;
        this.maxTokens = maxRetriesBanked * COST_OF_RETRY;
    }

    public synchronized void recordRequest() {
        tokens = Math.min(maxTokens, tokens + depositPerRequest);
    }

    public synchronized boolean tryAcquireRetry() {
        if (tokens >= COST_OF_RETRY) {
            tokens -= COST_OF_RETRY;
            return true;
        }
        return false;
    }
}
