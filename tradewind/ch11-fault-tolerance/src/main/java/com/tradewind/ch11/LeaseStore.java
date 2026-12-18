package com.tradewind.ch11;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * In-memory stand-in for the strongly consistent store (etcd, ZooKeeper, a DB row) that real leader election
 * needs. A lease is a lock that EXPIRES: a crashed holder cannot block everyone forever. Every new grant
 * gets a larger fencing token, because expiry alone cannot stop a paused holder from still acting.
 * Time comes from an injected Clock so tests control it exactly.
 */
public final class LeaseStore {

    public record Lease(String resource, String holder, long token, Instant expiresAt) {}

    private final Clock clock;
    private final Map<String, Lease> leases = new HashMap<>();
    private final Map<String, Long> lastToken = new HashMap<>();

    public LeaseStore(Clock clock) {
        this.clock = clock;
    }

    /** Acquire a free/expired lease, or extend our own live one. Empty = someone else holds it. */
    public synchronized Optional<Lease> tryAcquire(String resource, String holder, Duration ttl) {
        var now = clock.instant();
        var current = leases.get(resource);
        if (current != null && current.expiresAt().isAfter(now)) {
            if (!current.holder().equals(holder)) {
                return Optional.empty();
            }
            // renewal keeps the SAME token: the holder has been continuous, nobody else acted in between
            var renewed = new Lease(resource, holder, current.token(), now.plus(ttl));
            leases.put(resource, renewed);
            return Optional.of(renewed);
        }
        // free or expired: even the previous holder gets a NEW token, since someone else may have led meanwhile
        long token = lastToken.merge(resource, 1L, Long::sum);
        var granted = new Lease(resource, holder, token, now.plus(ttl));
        leases.put(resource, granted);
        return Optional.of(granted);
    }

    /** The live (non-expired) lease, if any. */
    public synchronized Optional<Lease> current(String resource) {
        var l = leases.get(resource);
        return l != null && l.expiresAt().isAfter(clock.instant()) ? Optional.of(l) : Optional.empty();
    }
}
