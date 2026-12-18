package com.tradewind.ch08;

import java.util.List;

/**
 * Picks the backend with the fewest in-flight requests. Round robin assumes equal request cost; when
 * costs vary (a report query vs a quote lookup) one node can pile up slow requests. Least-connections
 * reacts to actual load instead of assumed load. Ties go to the first node, which keeps tests deterministic.
 */
public final class LeastConnectionsBalancer implements LoadBalancer {
    private final List<Backend> backends;

    public LeastConnectionsBalancer(List<Backend> backends) { this.backends = List.copyOf(backends); }

    @Override
    public synchronized Backend pick(String key) {
        Backend best = null;
        for (Backend b : backends) {
            if (!b.healthy()) continue;
            if (best == null || b.activeConnections() < best.activeConnections()) best = b;
        }
        if (best == null) throw new NoHealthyBackendException();
        return best;
    }
}
