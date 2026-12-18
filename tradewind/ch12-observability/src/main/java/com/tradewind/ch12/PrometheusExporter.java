package com.tradewind.ch12;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/** Renders a registry in the Prometheus text exposition format (what /metrics returns). Output is sorted so it is diffable. */
public final class PrometheusExporter {
    private PrometheusExporter() {}

    public static String export(MetricsRegistry r) {
        StringBuilder sb = new StringBuilder();
        for (var e : new TreeMap<>(r.counters()).entrySet()) {
            header(sb, r, e.getKey(), "counter");
            for (var s : sorted(e.getValue()).entrySet())
                sb.append(e.getKey()).append(s.getKey()).append(' ').append(s.getValue().value()).append('\n');
        }
        for (var e : new TreeMap<>(r.gauges()).entrySet()) {
            header(sb, r, e.getKey(), "gauge");
            for (var s : sorted(e.getValue()).entrySet())
                sb.append(e.getKey()).append(s.getKey()).append(' ').append(num(s.getValue().value())).append('\n');
        }
        for (var e : new TreeMap<>(r.histograms()).entrySet()) {
            String name = e.getKey();
            header(sb, r, name, "histogram");
            for (var s : sortedEntries(e.getValue())) {
                Histogram h = s.getValue();
                double[] b = h.bounds();
                long[] cum = h.cumulativeCounts();
                for (int i = 0; i < cum.length; i++) {
                    String le = i < b.length ? num(b[i]) : "+Inf";
                    sb.append(name).append("_bucket").append(labels(s.getKey(), "le", le)).append(' ').append(cum[i]).append('\n');
                }
                sb.append(name).append("_sum").append(labels(s.getKey(), null, null)).append(' ').append(num(h.sum())).append('\n');
                sb.append(name).append("_count").append(labels(s.getKey(), null, null)).append(' ').append(h.count()).append('\n');
            }
        }
        return sb.toString();
    }

    private static <T> Map<String, T> sorted(Map<Map<String, String>, T> series) {
        Map<String, T> out = new TreeMap<>();
        series.forEach((k, v) -> out.put(labels(k, null, null), v));
        return out;
    }

    private static <T> java.util.List<Map.Entry<Map<String, String>, T>> sortedEntries(Map<Map<String, String>, T> series) {
        var list = new java.util.ArrayList<>(series.entrySet());
        list.sort(java.util.Comparator.comparing(en -> labels(en.getKey(), null, null)));
        return list;
    }

    private static void header(StringBuilder sb, MetricsRegistry r, String name, String type) {
        sb.append("# HELP ").append(name).append(' ').append(r.help(name)).append('\n');
        sb.append("# TYPE ").append(name).append(' ').append(type).append('\n');
    }

    static String labels(Map<String, String> labels, String extraKey, String extraValue) {
        Map<String, String> all = new LinkedHashMap<>(labels);
        if (extraKey != null) all.put(extraKey, extraValue); // le last, as Prometheus clients do
        if (all.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (var e : all.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append(e.getKey()).append("=\"").append(escape(e.getValue())).append('"');
        }
        return sb.append('}').toString();
    }

    // Label values are quoted strings: an unescaped quote or newline would corrupt the whole scrape.
    private static String escape(String v) {
        return v.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
    }

    private static String num(double d) {
        return d == Math.rint(d) && !Double.isInfinite(d) ? Long.toString((long) d) : Double.toString(d);
    }
}
