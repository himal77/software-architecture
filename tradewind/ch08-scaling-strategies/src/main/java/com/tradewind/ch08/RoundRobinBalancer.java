package com.tradewind.ch08;

import java.util.List;

/**
 * Plain round robin: simplest fair strategy when instances are identical and requests cost about the same.
 * Skips unhealthy backends so a failed instance does not receive traffic while the health check catches up.
 */
public final class RoundRobinBalancer implements LoadBalancer {
    private final List<Backend> backends;
    private int next = 0;

    public RoundRobinBalancer(List<Backend> backends) { this.backends = List.copyOf(backends); }

    @Override
    public synchronized Backend pick(String key) {
        for (int i = 0; i < backends.size(); i++) {
            Backend b = backends.get(next);
            next = (next + 1) % backends.size();
            if (b.healthy()) return b;
        }
        throw new NoHealthyBackendException();
    }
}
