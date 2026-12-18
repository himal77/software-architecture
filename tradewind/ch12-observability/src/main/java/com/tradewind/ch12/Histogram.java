package com.tradewind.ch12;

import java.util.Arrays;

/**
 * Fixed-bucket histogram (Prometheus style). Buckets are chosen up front, so memory is constant no matter how
 * many observations arrive, and histograms from many instances can be summed bucket by bucket. Averages cannot be
 * aggregated that way and percentiles of percentiles are meaningless, which is why we export buckets.
 * Percentiles are ESTIMATES: the error is bounded by the width of the bucket the percentile falls into.
 */
public final class Histogram {
    private final double[] bounds;   // finite upper bounds, ascending; an implicit +Inf bucket follows
    private final long[] counts;     // per-bucket (non-cumulative); length = bounds.length + 1
    private double sum;
    private long total;

    public Histogram(double... upperBounds) {
        if (upperBounds.length == 0) throw new IllegalArgumentException("need at least one bucket");
        for (int i = 1; i < upperBounds.length; i++)
            if (upperBounds[i] <= upperBounds[i - 1]) throw new IllegalArgumentException("bounds must be strictly ascending");
        this.bounds = upperBounds.clone();
        this.counts = new long[bounds.length + 1];
    }

    public synchronized void observe(double v) {
        int i = 0;
        while (i < bounds.length && v > bounds[i]) i++; // "le" semantics: bucket holds values <= bound
        counts[i]++;
        sum += v;
        total++;
    }

    public synchronized long count() { return total; }
    public synchronized double sum() { return sum; }
    public double[] bounds() { return bounds.clone(); }

    /** Cumulative counts per bound, with the last entry being +Inf (equals count()). Prometheus wants cumulative. */
    public synchronized long[] cumulativeCounts() {
        long[] c = new long[counts.length];
        long run = 0;
        for (int i = 0; i < counts.length; i++) { run += counts[i]; c[i] = run; }
        return c;
    }

    /** Linear interpolation inside the bucket holding the rank, like PromQL histogram_quantile. */
    public synchronized double percentile(double q) {
        if (q < 0 || q > 1) throw new IllegalArgumentException("q must be in [0,1]");
        if (total == 0) return Double.NaN;
        double rank = q * total;
        long before = 0;
        for (int i = 0; i < counts.length; i++) {
            long after = before + counts[i];
            if (after >= rank && counts[i] > 0) {
                // Everything above the last finite bound is unknowable; report the bound rather than invent a number.
                if (i == bounds.length) return bounds[bounds.length - 1];
                double lower = i == 0 ? 0 : bounds[i - 1];
                double fraction = (rank - before) / counts[i];
                return lower + (bounds[i] - lower) * fraction;
            }
            before = after;
        }
        return bounds[bounds.length - 1];
    }

    @Override public String toString() { return "Histogram" + Arrays.toString(counts); }
}
