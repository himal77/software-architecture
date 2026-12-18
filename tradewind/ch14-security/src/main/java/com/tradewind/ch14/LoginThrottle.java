package com.tradewind.ch14;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * Slows credential stuffing and brute force: after {@code maxFailures} consecutive failures the key is
 * locked, and each further failure doubles the lockout up to a cap. Keyed by account AND source IP in
 * practice; keying by account alone lets an attacker lock a victim out on purpose (a DoS), which is why
 * the lockout is short and exponential rather than permanent.
 */
public final class LoginThrottle {
    private record State(int failures, Instant lockedUntil, Instant lastFailure) {}

    private final Clock clock;
    private final int maxFailures;
    private final Duration baseLockout;
    private final Duration maxLockout;
    private final Duration failureWindow;
    private final Map<String, State> states = new HashMap<>();

    public LoginThrottle(Clock clock, int maxFailures, Duration baseLockout, Duration maxLockout, Duration failureWindow) {
        this.clock = clock;
        this.maxFailures = maxFailures;
        this.baseLockout = baseLockout;
        this.maxLockout = maxLockout;
        this.failureWindow = failureWindow;
    }

    /** Time the caller must wait before another attempt, ZERO if allowed. Check BEFORE verifying the password. */
    public synchronized Duration retryAfter(String key) {
        State s = states.get(key);
        if (s == null || s.lockedUntil() == null) return Duration.ZERO;
        Duration left = Duration.between(clock.instant(), s.lockedUntil());
        return left.isNegative() ? Duration.ZERO : left;
    }

    public synchronized void recordFailure(String key) {
        Instant now = clock.instant();
        State s = states.get(key);
        int failures = 1;
        if (s != null && Duration.between(s.lastFailure(), now).compareTo(failureWindow) <= 0) failures = s.failures() + 1;
        Instant lockedUntil = null;
        if (failures >= maxFailures) {
            int doublings = Math.min(failures - maxFailures, 30);
            Duration d = baseLockout.multipliedBy(1L << doublings);
            if (d.compareTo(maxLockout) > 0) d = maxLockout;
            lockedUntil = now.plus(d);
        }
        states.put(key, new State(failures, lockedUntil, now));
    }

    public synchronized void recordSuccess(String key) { states.remove(key); }
}
