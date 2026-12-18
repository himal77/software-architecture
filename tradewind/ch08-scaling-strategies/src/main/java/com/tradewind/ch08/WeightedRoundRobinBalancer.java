package com.tradewind.ch08;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Smooth weighted round robin (the nginx algorithm). A naive version sends weight=5 of 7 requests in a
 * row to the big node (a a a a a b c), creating bursts. The smooth variant interleaves them
 * (a a b a c a a) with exactly the same long-run ratio, so no instance sees a spike it did not earn.
 * Weights let a mixed fleet (e.g. 8-core and 2-core nodes during a migration) share load proportionally.
 */
public final class WeightedRoundRobinBalancer implements LoadBalancer {
    private final List<Backend> backends;
    private final Map<Backend, Integer> current = new HashMap<>();

    public WeightedRoundRobinBalancer(List<Backend> backends) {
        this.backends = List.copyOf(backends);
        this.backends.forEach(b -> current.put(b, 0));
    }

    @Override
    public synchronized Backend pick(String key) {
        int total = 0;
        Backend best = null;
        for (Backend b : backends) {
            if (!b.healthy()) continue;
            int c = current.merge(b, b.weight(), Integer::sum);
            total += b.weight();
            if (best == null || c > current.get(best)) best = b;
        }
        if (best == null) throw new NoHealthyBackendException();
        // Subtracting the TOTAL (of healthy nodes) keeps the sum of current weights at zero,
        // which is what guarantees the schedule is periodic and proportional.
        current.merge(best, -total, Integer::sum);
        return best;
    }
}
