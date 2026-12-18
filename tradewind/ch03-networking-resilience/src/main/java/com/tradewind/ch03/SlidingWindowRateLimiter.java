package com.tradewind.ch03;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Sliding-window LOG: remembers the timestamp of each admitted request and counts those in the last window.
 * Exact, with no boundary artefact: a fixed-window counter lets a client send {@code limit} at 11:59:59 and
 * another {@code limit} at 12:00:00, i.e. double the limit in two seconds. The price is O(limit) memory per client,
 * which is why high-volume gateways use the sliding-window COUNTER approximation instead.
 */
public class SlidingWindowRateLimiter implements RateLimiter {
    private final int limit;
    private final long windowMillis;
    private final Clock clock;
    private final Deque<Long> admitted = new ArrayDeque<>();

    public SlidingWindowRateLimiter(int limit, Duration window, Clock clock) {
        this.limit = limit;
        this.windowMillis = window.toMillis();
        this.clock = clock;
    }

    @Override
    public synchronized boolean tryAcquire() {
        long now = clock.millis();
        while (!admitted.isEmpty() && admitted.peekFirst() <= now - windowMillis) {
            admitted.pollFirst();
        }
        if (admitted.size() >= limit) {
            return false;                  // rejected requests are not recorded, or a hammering client never recovers
        }
        admitted.addLast(now);
        return true;
    }
}
