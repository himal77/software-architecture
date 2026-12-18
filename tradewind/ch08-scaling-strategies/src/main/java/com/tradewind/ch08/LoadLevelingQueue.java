package com.tradewind.ch08;

import java.util.ArrayList;
import java.util.List;

/**
 * Queue-based load leveling: producers burst, the consumer drains at a fixed rate it can sustain.
 * The queue is a shock absorber, so the downstream (e.g. the settlement system) is sized for the
 * average, not the spike. Bounded capacity is deliberate: an unbounded queue only converts overload
 * into unbounded latency and memory; rejecting excess is back-pressure the producer can act on.
 * Discrete "ticks" (e.g. one second) keep the simulation deterministic.
 */
public final class LoadLevelingQueue {
    public record Result(int maxDepth, int rejected, int ticksUntilEmpty, List<Integer> processedPerTick) {}

    private final int drainPerTick;
    private final int capacity;
    private int depth = 0;
    private int maxDepth = 0;
    private int rejected = 0;
    private final List<Integer> processed = new ArrayList<>();

    public LoadLevelingQueue(int drainPerTick, int capacity) {
        this.drainPerTick = drainPerTick; this.capacity = capacity;
    }

    /** One time step: accept arrivals (up to capacity), then the worker drains at most drainPerTick. */
    public void tick(int arrivals) {
        int accepted = Math.min(arrivals, capacity - depth);
        rejected += arrivals - accepted;
        depth += accepted;
        maxDepth = Math.max(maxDepth, depth);
        int done = Math.min(depth, drainPerTick);
        depth -= done;
        processed.add(done);
    }

    public int depth() { return depth; }

    public Result run(int[] arrivalsPerTick) {
        for (int a : arrivalsPerTick) tick(a);
        int ticks = arrivalsPerTick.length;
        while (depth > 0) { tick(0); ticks++; }
        return new Result(maxDepth, rejected, ticks, List.copyOf(processed));
    }
}
