package com.tradewind.ch12;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.random.RandomGenerator;

/**
 * An in-memory service hop, used to show context propagation without a network. The essential behaviour is
 * identical to real middleware: read headers, open a scope, make a child span, put the NEW context in the
 * outgoing headers. Forgetting that last step is the classic "broken trace" bug.
 */
public final class SimulatedService {
    public record Span(String service, String traceId, String spanId, String parentSpanId) {}

    private final String name;
    private final SimulatedService downstream;
    private final RandomGenerator rnd;
    private final List<Span> spanSink;
    private final StructuredLogger log;

    public SimulatedService(String name, SimulatedService downstream, RandomGenerator rnd, List<Span> spanSink,
                            Clock clock, Consumer<String> logSink) {
        this.name = name;
        this.downstream = downstream;
        this.rnd = rnd;
        this.spanSink = spanSink;
        this.log = new StructuredLogger(name, clock, logSink);
    }

    public void handle(Map<String, String> headers) {
        TraceContext incoming = TraceContext.parse(headers.get("traceparent")).orElse(null);
        TraceContext mine = incoming == null ? TraceContext.newRoot(rnd, true) : incoming.child(rnd);
        String parentSpan = incoming == null ? null : incoming.spanId();
        String correlation = headers.getOrDefault("x-correlation-id",
                UUID.nameUUIDFromBytes(mine.traceId().getBytes()).toString());
        spanSink.add(new Span(name, mine.traceId(), mine.spanId(), parentSpan));
        try (var scope = CorrelationContext.open(correlation, mine.traceId())) {
            log.info("handling request");
            if (downstream != null) {
                Map<String, String> out = new HashMap<>(headers);
                out.put("traceparent", mine.format());   // propagate OUR span as the parent of the next hop
                out.put("x-correlation-id", correlation);
                downstream.handle(out);
            }
            log.info("done");
        }
    }
}
