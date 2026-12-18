package com.tradewind.ch03;

import java.time.Clock;

/**
 * Token bucket: sustained rate = refill rate, burst = capacity. This is the choice for APIs that should tolerate a
 * client's short burst (a trader hitting "refresh" five times) while capping the long-run average.
 *
 * Tokens are refilled lazily on each call from the elapsed time, so no background thread is needed and the whole
 * thing is driven by the injected Clock. Integer millisecond arithmetic (tokens scaled by 1000) avoids drifting
 * floating-point error in the refill.
 */
public class TokenBucketRateLimiter implements RateLimiter {
    private final long capacityMilli;
    private final long refillPerSecond;
    private final Clock clock;

    private long tokensMilli;
    private long lastRefillMillis;

    public TokenBucketRateLimiter(long capacity, long refillPerSecond, Clock clock) {
        this.capacityMilli = capacity * 1000;
        this.refillPerSecond = refillPerSecond;
        this.clock = clock;
        this.tokensMilli = capacityMilli;                 // start full: a new client may burst immediately
        this.lastRefillMillis = clock.millis();
    }

    @Override
    public synchronized boolean tryAcquire() {
        refill();
        if (tokensMilli >= 1000) {
            tokensMilli -= 1000;
            return true;
        }
        return false;
    }

    private void refill() {
        long now = clock.millis();
        long elapsed = Math.max(0, now - lastRefillMillis);    // never go backwards if the clock is stepped back
        tokensMilli = Math.min(capacityMilli, tokensMilli + elapsed * refillPerSecond);
        lastRefillMillis = now;
    }
}
