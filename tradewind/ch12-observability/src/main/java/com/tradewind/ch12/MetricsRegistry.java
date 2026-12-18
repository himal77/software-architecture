package com.tradewind.ch12;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Registry of labelled metrics with a cardinality guard.
 *
 * Every distinct label combination is a separate time series stored forever by the backend. A label such as
 * user_id turns one metric into millions of series, which blows up memory and cost in Prometheus (and bills in
 * hosted vendors). The guard fails loudly in dev/test instead of failing the monitoring system in production.
 * Per-user detail belongs in logs and traces, which are built for high cardinality.
 */
public final class MetricsRegistry {
    /** Label NAMES that are unbounded by nature. Rejected up front, regardless of how few values we have seen. */
    private static final Set<String> FORBIDDEN_LABELS = Set.of("user_id", "userid", "account_id", "email", "trace_id",
            "request_id", "order_id", "session_id", "ip");

    private final int maxSeriesPerMetric;
    private final Map<String, Map<Map<String, String>, Counter>> counters = new ConcurrentHashMap<>();
    private final Map<String, Map<Map<String, String>, Gauge>> gauges = new ConcurrentHashMap<>();
    private final Map<String, Map<Map<String, String>, Histogram>> histograms = new ConcurrentHashMap<>();
    private final Map<String, double[]> histogramBounds = new ConcurrentHashMap<>();
    private final Map<String, String> help = new ConcurrentHashMap<>();

    public MetricsRegistry(int maxSeriesPerMetric) { this.maxSeriesPerMetric = maxSeriesPerMetric; }

    public Counter counter(String name, String helpText, Map<String, String> labels) {
        help.putIfAbsent(name, helpText);
        return series(counters, name, labels, Counter::new);
    }

    public Gauge gauge(String name, String helpText, Map<String, String> labels) {
        help.putIfAbsent(name, helpText);
        return series(gauges, name, labels, Gauge::new);
    }

    public Histogram histogram(String name, String helpText, Map<String, String> labels, double... bounds) {
        help.putIfAbsent(name, helpText);
        histogramBounds.putIfAbsent(name, bounds.clone());
        return series(histograms, name, labels, () -> new Histogram(histogramBounds.get(name)));
    }

    private <T> T series(Map<String, Map<Map<String, String>, T>> store, String name,
                         Map<String, String> labels, Supplier<T> factory) {
        for (String key : labels.keySet())
            if (FORBIDDEN_LABELS.contains(key.toLowerCase()))
                throw new CardinalityExceededException("label '" + key + "' is unbounded; put it in logs/traces, not metrics");
        Map<Map<String, String>, T> perMetric = store.computeIfAbsent(name, n -> new ConcurrentHashMap<>());
        Map<String, String> key = new TreeMap<>(labels); // canonical order so {a,b} == {b,a}
        synchronized (perMetric) { // check-then-insert must be atomic or the limit can be overshot
            T existing = perMetric.get(key);
            if (existing != null) return existing;
            if (perMetric.size() >= maxSeriesPerMetric)
                throw new CardinalityExceededException(name + " already has " + perMetric.size() + " series (limit "
                        + maxSeriesPerMetric + "); refusing new label set " + key);
            T created = factory.get();
            perMetric.put(key, created);
            return created;
        }
    }

    public int seriesCount(String name) {
        int n = 0;
        for (var store : List.of(counters, gauges, histograms)) {
            var m = store.get(name);
            if (m != null) n += m.size();
        }
        return n;
    }

    Map<String, Map<Map<String, String>, Counter>> counters() { return counters; }
    Map<String, Map<Map<String, String>, Gauge>> gauges() { return gauges; }
    Map<String, Map<Map<String, String>, Histogram>> histograms() { return histograms; }
    String help(String name) { return help.getOrDefault(name, ""); }
}
