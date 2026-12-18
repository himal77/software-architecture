package com.tradewind.ch11;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Primary plus replicas with heartbeat-based failure detection. The detector is deliberately a timeout, not
 * a certainty: a slow node and a dead node look the same, so the timeout trades detection speed against
 * false failovers. The epoch increases on every promotion so downstream parties can tell leadership terms
 * apart (the same idea as a fencing token).
 */
public final class FailoverGroup {
    private final Clock clock;
    private final Duration timeout;
    private final Map<String, Instant> lastHeartbeat = new LinkedHashMap<>();
    private String primary;
    private long epoch = 1;

    public FailoverGroup(Clock clock, Duration heartbeatTimeout, List<String> nodes) {
        if (nodes.isEmpty()) throw new IllegalArgumentException("need at least one node");
        this.clock = clock;
        this.timeout = heartbeatTimeout;
        nodes.forEach(n -> lastHeartbeat.put(n, clock.instant()));
        this.primary = nodes.get(0);
    }

    public void heartbeat(String node) {
        if (!lastHeartbeat.containsKey(node)) throw new IllegalArgumentException("unknown node " + node);
        lastHeartbeat.put(node, clock.instant());
    }

    public boolean isHealthy(String node) {
        return !clock.instant().isAfter(lastHeartbeat.get(node).plus(timeout));
    }

    /**
     * Run periodically. Promotes the healthy replica with the freshest heartbeat when the primary is down.
     * A recovered old primary does NOT take the role back: flapping between nodes causes more outages than
     * it prevents, so it rejoins as a replica.
     */
    public Optional<String> evaluate() {
        if (primary != null && isHealthy(primary)) {
            return Optional.of(primary);
        }
        primary = lastHeartbeat.entrySet().stream()
                .filter(e -> isHealthy(e.getKey()))
                .max(Map.Entry.<String, Instant>comparingByValue())
                .map(Map.Entry::getKey)
                .orElse(null);
        if (primary != null) epoch++;
        return Optional.ofNullable(primary);
    }

    public Optional<String> primary() { return Optional.ofNullable(primary); }

    public long epoch() { return epoch; }
}
