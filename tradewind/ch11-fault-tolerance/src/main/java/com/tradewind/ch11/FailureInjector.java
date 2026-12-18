package com.tradewind.ch11;

import java.time.Duration;
import java.util.Random;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * A tiny chaos harness. Failures are driven by a SEEDED Random so a chaos run that finds a bug can be
 * replayed exactly; latency is reported to a sink instead of sleeping, so tests stay fast and deterministic.
 */
public final class FailureInjector {

    public static class InjectedFailureException extends RuntimeException {
        public InjectedFailureException() {
            super("injected failure");
        }
    }

    private final Random random;
    private final double failureProbability;
    private final double latencyProbability;
    private final Duration latency;
    private final Consumer<Duration> latencySink;
    private int failures;
    private int delays;
    private int calls;

    public FailureInjector(long seed, double failureProbability, double latencyProbability,
                           Duration latency, Consumer<Duration> latencySink) {
        this.random = new Random(seed);
        this.failureProbability = failureProbability;
        this.latencyProbability = latencyProbability;
        this.latency = latency;
        this.latencySink = latencySink;
    }

    public <T> T call(Supplier<T> target) {
        calls++;
        if (random.nextDouble() < latencyProbability) {
            delays++;
            latencySink.accept(latency);
        }
        if (random.nextDouble() < failureProbability) {
            failures++;
            throw new InjectedFailureException();
        }
        return target.get();
    }

    public int calls() { return calls; }

    public int injectedFailures() { return failures; }

    public int injectedDelays() { return delays; }
}
