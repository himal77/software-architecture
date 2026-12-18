package com.tradewind.ch09;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Measurement helpers: sharding decisions should be argued with numbers, not intuition. */
public final class ShardMetrics {
    private ShardMetrics() {}

    /** Keys per shard. */
    public static Map<String, Integer> load(ShardRouter router, List<String> keys) {
        Map<String, Integer> counts = new HashMap<>();
        for (String k : keys) counts.merge(router.shardFor(k), 1, Integer::sum);
        return counts;
    }

    /** Fraction of keys whose owner differs between two placements = the data you must physically move. */
    public static double movedFraction(Map<String, String> before, ShardRouter after) {
        int moved = 0;
        for (var e : before.entrySet()) if (!e.getValue().equals(after.shardFor(e.getKey()))) moved++;
        return (double) moved / before.size();
    }

    /** Snapshot placement NOW (a mutable ring would otherwise change under our "before" picture). */
    public static Map<String, String> snapshot(ShardRouter router, List<String> keys) {
        Map<String, String> m = new HashMap<>();
        for (String k : keys) m.put(k, router.shardFor(k));
        return m;
    }

    /** Standard deviation of load divided by mean: scale-free, so 1k and 1M keys are comparable. */
    public static double relativeStdDev(Collection<Integer> loads) {
        double mean = loads.stream().mapToInt(Integer::intValue).average().orElse(0);
        if (mean == 0) return 0;
        double var = loads.stream().mapToDouble(l -> (l - mean) * (l - mean)).average().orElse(0);
        return Math.sqrt(var) / mean;
    }

    public static List<String> syntheticKeys(int n) {
        return java.util.stream.IntStream.range(0, n).mapToObj(i -> "acct-" + i).toList();
    }
}
