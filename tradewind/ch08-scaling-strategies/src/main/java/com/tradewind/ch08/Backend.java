package com.tradewind.ch08;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * One instance behind the load balancer. Health and in-flight connections live here (not in the
 * balancer) because they are facts about the instance that several balancing strategies share.
 */
public final class Backend {
    private final String id;
    private final int weight;
    private volatile boolean healthy = true;
    private final AtomicInteger active = new AtomicInteger();

    public Backend(String id, int weight) {
        if (weight <= 0) throw new IllegalArgumentException("weight must be positive");
        this.id = id;
        this.weight = weight;
    }

    public Backend(String id) { this(id, 1); }

    public String id() { return id; }
    public int weight() { return weight; }
    public boolean healthy() { return healthy; }
    public void markHealthy(boolean h) { this.healthy = h; }
    public int activeConnections() { return active.get(); }
    public void open() { active.incrementAndGet(); }
    public void close() { active.updateAndGet(v -> Math.max(0, v - 1)); }

    @Override public String toString() { return id; }
}
