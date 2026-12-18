package com.tradewind.ch03;

import com.tradewind.ch03.Exceptions.CircuitOpenException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * CLOSED -> (N consecutive failures) -> OPEN -> (wait elapsed) -> HALF_OPEN -> success: CLOSED / failure: OPEN.
 *
 * Choices worth knowing:
 *  - Time comes from an injected Clock, so "wait 30 s" is testable in microseconds.
 *  - HALF_OPEN lets exactly ONE probe through. If every waiting caller probed at once, a service that is only
 *    just recovering would be hit by the whole backlog (a thundering herd) and fall over again.
 *  - Only failures the {@code countsAsFailure} predicate accepts move the breaker. A business rejection such as
 *    "insufficient funds" proves the downstream is healthy; counting it would open the circuit on a working service.
 *  - The call itself runs outside the lock: holding a lock across a slow remote call would serialize all callers,
 *    the very thing a breaker exists to prevent.
 */
public class CircuitBreaker {

    public enum State { CLOSED, OPEN, HALF_OPEN }

    private final String name;
    private final int failureThreshold;
    private final Duration openDuration;
    private final Clock clock;
    private final Predicate<Throwable> countsAsFailure;

    private State state = State.CLOSED;
    private int consecutiveFailures;
    private Instant openedAt;
    private boolean probeInFlight;

    public CircuitBreaker(String name, int failureThreshold, Duration openDuration, Clock clock,
                          Predicate<Throwable> countsAsFailure) {
        if (failureThreshold < 1) throw new IllegalArgumentException("failureThreshold must be >= 1");
        this.name = name;
        this.failureThreshold = failureThreshold;
        this.openDuration = openDuration;
        this.clock = clock;
        this.countsAsFailure = countsAsFailure;
    }

    public <T> T call(Supplier<T> operation) {
        boolean isProbe = acquirePermission();
        T result;
        try {
            result = operation.get();
        } catch (RuntimeException e) {
            if (countsAsFailure.test(e)) {
                onFailure(isProbe);
            } else {
                onSuccess(isProbe);        // the downstream answered coherently: it is alive
            }
            throw e;
        }
        onSuccess(isProbe);
        return result;
    }

    /** @return true if this call is the single half-open probe. */
    private synchronized boolean acquirePermission() {
        if (state == State.OPEN) {
            if (clock.instant().isBefore(openedAt.plus(openDuration))) {
                throw new CircuitOpenException(name);
            }
            state = State.HALF_OPEN;
            probeInFlight = false;
        }
        if (state == State.HALF_OPEN) {
            if (probeInFlight) throw new CircuitOpenException(name);
            probeInFlight = true;
            return true;
        }
        return false;
    }

    private synchronized void onSuccess(boolean wasProbe) {
        if (wasProbe) {
            state = State.CLOSED;
            probeInFlight = false;
        }
        if (state == State.CLOSED) consecutiveFailures = 0;
    }

    private synchronized void onFailure(boolean wasProbe) {
        if (wasProbe) {
            trip();                      // the probe failed: back to waiting, full duration again
            return;
        }
        if (state == State.CLOSED && ++consecutiveFailures >= failureThreshold) {
            trip();
        }
    }

    private void trip() {
        state = State.OPEN;
        openedAt = clock.instant();
        probeInFlight = false;
        consecutiveFailures = 0;
    }

    public synchronized State state() {
        // Report HALF_OPEN once the wait has elapsed even if nobody has called yet, so dashboards are truthful.
        if (state == State.OPEN && !clock.instant().isBefore(openedAt.plus(openDuration))) {
            return State.HALF_OPEN;
        }
        return state;
    }
}
