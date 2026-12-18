package com.tradewind.ch12;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * JSON-lines logger. One JSON object per line means a log pipeline can index fields instead of regex-parsing
 * prose. The correlation id is pulled from {@link CorrelationContext} automatically, so developers cannot forget
 * it. Sensitive keys are redacted at the logger because "remember not to log the token" never survives code review.
 */
public final class StructuredLogger {
    private static final Set<String> SENSITIVE = Set.of("password", "token", "secret", "authorization", "apikey", "api_key");

    private final String service;
    private final Clock clock;
    private final Consumer<String> sink;

    public StructuredLogger(String service, Clock clock, Consumer<String> sink) {
        this.service = service;
        this.clock = clock;
        this.sink = sink;
    }

    public void info(String message, Map<String, ?> fields) { log("INFO", message, fields); }
    public void error(String message, Map<String, ?> fields) { log("ERROR", message, fields); }
    public void info(String message) { log("INFO", message, Map.of()); }

    private void log(String level, String message, Map<String, ?> fields) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("ts", clock.instant().toString());
        line.put("level", level);
        line.put("service", service);
        CorrelationContext.current().ifPresent(c -> {
            line.put("correlation_id", c.correlationId());
            if (c.traceId() != null) line.put("trace_id", c.traceId());
        });
        line.put("msg", message);
        fields.forEach((k, v) -> line.put(k, SENSITIVE.contains(k.toLowerCase()) ? "[REDACTED]" : v));
        sink.accept(toJson(line));
    }

    static String toJson(Map<String, Object> m) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (var e : m.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(esc(e.getKey())).append("\":");
            Object v = e.getValue();
            if (v instanceof Number || v instanceof Boolean) sb.append(v);
            else sb.append('"').append(esc(String.valueOf(v))).append('"');
        }
        return sb.append('}').toString();
    }

    private static String esc(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> { if (c < 0x20) sb.append(String.format("\\u%04x", (int) c)); else sb.append(c); }
            }
        }
        return sb.toString();
    }
}
