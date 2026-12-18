package com.tradewind.ch11;

import java.time.Duration;
import java.util.Optional;

/**
 * One node's view of leader election. {@link #campaign()} is called periodically (more often than the ttl):
 * it both acquires and renews. Note the two different questions:
 * <ul>
 *   <li>{@link #believesLeader()}: what this node THINKS, from its last successful campaign. Can be stale
 *       after a GC pause or network partition, which is exactly why fencing exists.</li>
 *   <li>{@link #isLeader()}: what the lease store says right now.</li>
 * </ul>
 */
public final class LeaseLeaderElection {
    private final LeaseStore store;
    private final String resource;
    private final String nodeId;
    private final Duration ttl;
    private LeaseStore.Lease held;

    public LeaseLeaderElection(LeaseStore store, String resource, String nodeId, Duration ttl) {
        this.store = store;
        this.resource = resource;
        this.nodeId = nodeId;
        this.ttl = ttl;
    }

    public Optional<LeaseStore.Lease> campaign() {
        held = store.tryAcquire(resource, nodeId, ttl).orElse(null);
        return Optional.ofNullable(held);
    }

    public boolean believesLeader() {
        return held != null;
    }

    public boolean isLeader() {
        return held != null && store.current(resource)
                .filter(l -> l.holder().equals(nodeId) && l.token() == held.token())
                .isPresent();
    }

    /** The token to attach to every write while leading. */
    public long fencingToken() {
        if (held == null) throw new IllegalStateException(nodeId + " has never held the lease");
        return held.token();
    }

    public String nodeId() { return nodeId; }
}
