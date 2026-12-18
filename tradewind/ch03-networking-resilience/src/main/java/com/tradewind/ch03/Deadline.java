package com.tradewind.ch03;

import com.tradewind.ch03.Exceptions.DeadlineExceededException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * An absolute point in time by which the whole user request must finish, passed down every hop (gRPC deadlines,
 * the "X-Request-Deadline" header). Hops compute {@code remaining()} instead of each applying a fresh fixed timeout:
 * with fixed 5 s timeouts at three layers, the user may wait 15 s for an answer nobody is still waiting for,
 * and every layer keeps burning capacity on work the caller has already abandoned.
 */
public final class Deadline {
    private final Clock clock;
    private final Instant expiresAt;

    private Deadline(Clock clock, Instant expiresAt) {
        this.clock = clock;
        this.expiresAt = expiresAt;
    }

    public static Deadline after(Clock clock, Duration budget) {
        return new Deadline(clock, clock.instant().plus(budget));
    }

    public static Deadline unbounded(Clock clock) {
        return new Deadline(clock, Instant.MAX);
    }

    public Duration remaining() {
        if (expiresAt.equals(Instant.MAX)) return Duration.ofDays(365_000);
        Duration d = Duration.between(clock.instant(), expiresAt);
        return d.isNegative() ? Duration.ZERO : d;
    }

    public boolean isExpired() {
        return remaining().isZero();
    }

    /** Timeout for the next hop: never more than {@code cap}, never more than what the caller still has. */
    public Duration timeoutFor(Duration cap) {
        Duration rem = remaining();
        if (rem.isZero()) throw new DeadlineExceededException();
        return rem.compareTo(cap) < 0 ? rem : cap;
    }
}
