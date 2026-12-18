package com.tradewind.ch08;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Target-utilisation autoscaler modelled on the Kubernetes HPA:
 * {@code desired = ceil(current * metric / target)}, clamped to [min, max].
 *
 * <p>Asymmetric on purpose: scale UP immediately (users are waiting), scale DOWN only when every
 * recommendation in the stabilisation window agrees (a brief lull must not remove capacity we need
 * again in 2 minutes; flapping costs cold starts and cache warmups). A tolerance band ignores noise.
 */
public final class AutoscalerPolicy {
    private record Rec(Instant at, int desired) {}

    private final double target;
    private final int min;
    private final int max;
    private final Duration scaleDownWindow;
    private final double tolerance;
    private final Clock clock;
    private final Deque<Rec> history = new ArrayDeque<>();

    public AutoscalerPolicy(double target, int min, int max, Duration scaleDownWindow, double tolerance, Clock clock) {
        if (target <= 0 || min < 1 || max < min) throw new IllegalArgumentException("bad bounds");
        this.target = target; this.min = min; this.max = max;
        this.scaleDownWindow = scaleDownWindow; this.tolerance = tolerance; this.clock = clock;
    }

    /** @param metric current average utilisation per replica (same unit as target). Returns the replica count to run. */
    public int evaluate(int currentReplicas, double metric) {
        Instant now = clock.instant();
        double ratio = metric / target;
        int desired = Math.abs(ratio - 1.0) <= tolerance
                ? currentReplicas
                : (int) Math.ceil(currentReplicas * ratio);
        desired = Math.max(min, Math.min(max, desired));

        history.addLast(new Rec(now, desired));
        while (!history.isEmpty() && history.peekFirst().at().isBefore(now.minus(scaleDownWindow))) {
            history.removeFirst();
        }
        if (desired > currentReplicas) return desired; // fast up

        // Slow down: take the highest recommendation seen in the window, never above what we run now.
        int stabilised = history.stream().mapToInt(Rec::desired).max().orElse(desired);
        return Math.min(currentReplicas, stabilised);
    }
}
