package com.tradewind.ch12;

import java.util.Optional;
import java.util.random.RandomGenerator;
import java.util.regex.Pattern;

/**
 * W3C Trace Context "traceparent": {@code version-traceid-parentid-flags}, e.g.
 * {@code 00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01}.
 * The trace id stays constant across the whole request; each hop mints a new span id and remembers its parent.
 * Following the standard (instead of a homegrown header) lets any vendor's agent join our traces.
 */
public record TraceContext(String traceId, String spanId, boolean sampled) {
    private static final Pattern HEX32 = Pattern.compile("[0-9a-f]{32}");
    private static final Pattern HEX16 = Pattern.compile("[0-9a-f]{16}");
    private static final Pattern HEX2 = Pattern.compile("[0-9a-f]{2}");

    public TraceContext {
        if (!HEX32.matcher(traceId).matches() || traceId.equals("0".repeat(32))) throw new IllegalArgumentException("bad trace id");
        if (!HEX16.matcher(spanId).matches() || spanId.equals("0".repeat(16))) throw new IllegalArgumentException("bad span id");
    }

    public static TraceContext newRoot(RandomGenerator rnd, boolean sampled) {
        return new TraceContext(randomHex(rnd, 32), randomHex(rnd, 16), sampled);
    }

    /** Same trace, new span: this is what each service does when it handles a call (it becomes the parent of the next). */
    public TraceContext child(RandomGenerator rnd) {
        return new TraceContext(traceId, randomHex(rnd, 16), sampled); // sampling decision is inherited: no half-traces
    }

    public String format() { return "00-" + traceId + "-" + spanId + "-" + (sampled ? "01" : "00"); }

    /** Returns empty for anything malformed: a bad header from a client must start a new trace, never fail the request. */
    public static Optional<TraceContext> parse(String header) {
        if (header == null) return Optional.empty();
        String[] p = header.trim().split("-", -1);
        if (p.length < 4 || !HEX2.matcher(p[0]).matches() || p[0].equals("ff")) return Optional.empty();
        if (p[0].equals("00") && p.length != 4) return Optional.empty(); // version 00 is exactly four fields
        if (!HEX2.matcher(p[3]).matches()) return Optional.empty();
        try {
            boolean sampled = (Integer.parseInt(p[3], 16) & 1) == 1; // only the lowest flag bit is defined
            return Optional.of(new TraceContext(p[1], p[2], sampled));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static String randomHex(RandomGenerator rnd, int len) {
        StringBuilder sb = new StringBuilder();
        do {
            sb.setLength(0);
            while (sb.length() < len) sb.append(String.format("%016x", rnd.nextLong()));
            sb.setLength(len);
        } while (sb.chars().allMatch(c -> c == '0')); // all-zero ids are invalid per the spec
        return sb.toString();
    }
}
