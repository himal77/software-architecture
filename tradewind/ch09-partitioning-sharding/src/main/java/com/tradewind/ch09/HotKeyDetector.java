package com.tradewind.ch09;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Counts accesses per key and flags keys taking a disproportionate share. Real systems do this over a
 * sliding window (or with a count-min sketch to bound memory); an exact counter keeps the idea visible.
 * A minimum sample size avoids flagging the first key seen as "100% of traffic".
 */
public final class HotKeyDetector {
    private final Map<String, Long> counts = new HashMap<>();
    private long total = 0;
    private final double shareThreshold;
    private final long minSamples;

    public HotKeyDetector(double shareThreshold, long minSamples) {
        this.shareThreshold = shareThreshold; this.minSamples = minSamples;
    }

    public void record(String key) {
        counts.merge(key, 1L, Long::sum);
        total++;
    }

    public List<String> hotKeys() {
        if (total < minSamples) return List.of();
        return counts.entrySet().stream()
                .filter(e -> (double) e.getValue() / total >= shareThreshold)
                .map(Map.Entry::getKey)
                .sorted()
                .toList();
    }
}
