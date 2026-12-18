package com.tradewind.ch13;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * SIGTERM handling that does not drop requests. Sequence, and why each step exists:
 *  1. Flip readiness to false. The endpoint controller removes the pod from Service endpoints, but that
 *     propagates asynchronously (kube-proxy, ingress, service mesh), so...
 *  2. ...keep ACCEPTING requests for a drain delay. Stopping the listener immediately would send connection errors
 *     to clients still being routed here. (Alternative: a preStop sleep in the pod spec.)
 *  3. Stop accepting, then wait for in-flight requests until a deadline that must be shorter than
 *     terminationGracePeriodSeconds, otherwise the kubelet sends SIGKILL anyway.
 * Time is injected (Clock + Sleeper) so tests run instantly and deterministically.
 */
public final class GracefulShutdown {
    @FunctionalInterface
    public interface Sleeper { void sleep(Duration d); }

    public record Result(boolean drainedCleanly, int abandonedRequests, List<String> events) {}

    private final HealthEndpoint health;
    private final Clock clock;
    private final Sleeper sleeper;
    private final Duration drainDelay;
    private final Duration maxInFlightWait;
    private final Duration pollInterval;
    private final AtomicInteger inFlight = new AtomicInteger();
    private volatile boolean accepting = true;

    public GracefulShutdown(HealthEndpoint health, Clock clock, Sleeper sleeper, Duration drainDelay,
                            Duration maxInFlightWait, Duration pollInterval) {
        this.health = health;
        this.clock = clock;
        this.sleeper = sleeper;
        this.drainDelay = drainDelay;
        this.maxInFlightWait = maxInFlightWait;
        this.pollInterval = pollInterval;
    }

    /** Called by the request filter. False means "refuse: we are past the drain delay". */
    public boolean requestStarted() {
        if (!accepting) return false;
        inFlight.incrementAndGet();
        return true;
    }

    public void requestFinished() { inFlight.decrementAndGet(); }
    public int inFlight() { return inFlight.get(); }

    /** Runs on SIGTERM (e.g. from a JVM shutdown hook). Blocks until drained or the deadline passes. */
    public Result shutdown() {
        List<String> events = new ArrayList<>();
        health.beginShutdown();
        events.add("readiness=false");
        sleeper.sleep(drainDelay);
        events.add("drain-delay-elapsed");
        accepting = false;
        events.add("stopped-accepting");

        Instant deadline = clock.instant().plus(maxInFlightWait);
        while (inFlight.get() > 0 && clock.instant().isBefore(deadline)) sleeper.sleep(pollInterval);

        int left = inFlight.get();
        events.add(left == 0 ? "drained" : "deadline-exceeded");
        return new Result(left == 0, left, events);
    }
}
