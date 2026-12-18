package com.tradewind.ch03;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimiterTest {

    private final FakeClock clock = new FakeClock();

    private static int admitted(RateLimiter limiter, int attempts) {
        int ok = 0;
        for (int i = 0; i < attempts; i++) if (limiter.tryAcquire()) ok++;
        return ok;
    }

    @Test
    void tokenBucketAllowsABurstUpToCapacityThenRejects() {
        var bucket = new TokenBucketRateLimiter(5, 1, clock);
        assertThat(admitted(bucket, 20)).isEqualTo(5);
    }

    @Test
    void tokenBucketRefillsAtTheConfiguredRate() {
        var bucket = new TokenBucketRateLimiter(5, 2, clock);      // 2 tokens per second
        admitted(bucket, 5);                                         // drain

        clock.advance(Duration.ofMillis(500));                       // +1 token
        assertThat(admitted(bucket, 10)).isEqualTo(1);

        clock.advance(Duration.ofSeconds(1));                        // +2 tokens
        assertThat(admitted(bucket, 10)).isEqualTo(2);
    }

    @Test
    void tokenBucketNeverRefillsAboveCapacity() {
        var bucket = new TokenBucketRateLimiter(3, 10, clock);
        admitted(bucket, 3);
        clock.advance(Duration.ofHours(1));
        assertThat(admitted(bucket, 100)).isEqualTo(3);              // long idle does not bank unlimited burst
    }

    @Test
    void slidingWindowAllowsLimitPerWindowAndFreesSlotsAsTheyAge() {
        var limiter = new SlidingWindowRateLimiter(3, Duration.ofSeconds(10), clock);
        assertThat(admitted(limiter, 5)).isEqualTo(3);

        clock.advance(Duration.ofSeconds(10));                       // the three timestamps just left the window
        assertThat(admitted(limiter, 5)).isEqualTo(3);
    }

    @Test
    void slidingWindowHasNoDoubleBurstAtTheWindowBoundary() {
        var limiter = new SlidingWindowRateLimiter(3, Duration.ofSeconds(10), clock);
        clock.advance(Duration.ofSeconds(9));
        assertThat(admitted(limiter, 3)).isEqualTo(3);               // end of a "fixed window"

        clock.advance(Duration.ofSeconds(2));                        // 2 s later: a fixed window would have reset
        assertThat(admitted(limiter, 3)).isEqualTo(0);               // 3 requests were seen only 2 s ago
        clock.advance(Duration.ofSeconds(8));
        assertThat(admitted(limiter, 3)).isEqualTo(3);
    }

    @Test
    void rejectedRequestsDoNotExtendTheClientsPenalty() {
        var limiter = new SlidingWindowRateLimiter(1, Duration.ofSeconds(10), clock);
        limiter.tryAcquire();
        for (int i = 0; i < 50; i++) limiter.tryAcquire();           // hammering while limited
        clock.advance(Duration.ofSeconds(10));
        assertThat(limiter.tryAcquire()).isTrue();
    }
}
