package com.tradewind.ch03;

/** Non-blocking admission check. Rejecting (HTTP 429 + Retry-After) is cheaper than queueing excess load. */
public interface RateLimiter {
    boolean tryAcquire();
}
