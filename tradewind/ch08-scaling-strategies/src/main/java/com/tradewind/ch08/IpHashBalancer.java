package com.tradewind.ch08;

import java.util.List;

/**
 * Sticky routing by key (client IP, session id, account id) using rendezvous (highest-random-weight)
 * hashing. Plain {@code hash % N} would reshuffle almost every client whenever a node fails; with
 * rendezvous hashing only the clients of the failed node move, and they spread across the survivors.
 * Use it when instances keep a warm per-key cache; it is a locality optimisation, not a correctness
 * mechanism (services must stay stateless).
 */
public final class IpHashBalancer implements LoadBalancer {
    private final List<Backend> backends;

    public IpHashBalancer(List<Backend> backends) { this.backends = List.copyOf(backends); }

    @Override
    public Backend pick(String key) {
        if (key == null) throw new IllegalArgumentException("key required for key-affinity balancing");
        Backend best = null;
        long bestScore = Long.MIN_VALUE;
        for (Backend b : backends) {
            if (!b.healthy()) continue;
            long score = Hashing.hash64(b.id() + "|" + key);
            if (best == null || score > bestScore) { best = b; bestScore = score; }
        }
        if (best == null) throw new NoHealthyBackendException();
        return best;
    }
}
