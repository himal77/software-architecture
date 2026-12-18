package com.tradewind.ch12;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.Test;

class LoggingAndTracingTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);

    private static RandomGenerator rnd(long seed) { return new java.util.Random(seed); }

    @Test
    void logLineIsOneJsonObjectWithEscaping() {
        List<String> out = new ArrayList<>();
        new StructuredLogger("orders", CLOCK, out::add).info("said \"hi\"\nbye", Map.of("qty", 5));
        assertThat(out).hasSize(1);
        assertThat(out.get(0)).startsWith("{\"ts\":\"2026-01-01T00:00:00Z\",\"level\":\"INFO\",\"service\":\"orders\"")
                .contains("\"msg\":\"said \\\"hi\\\"\\nbye\"").contains("\"qty\":5").doesNotContain("\n");
    }

    @Test
    void correlationIdAppearsOnEveryLineOfARequestAndNotAfter() {
        List<String> out = new ArrayList<>();
        var log = new StructuredLogger("orders", CLOCK, out::add);
        try (var scope = CorrelationContext.open("req-123")) {
            log.info("received");
            helperDeepInTheCallStack(log); // no id passed as a parameter
            log.error("failed", Map.of());
        }
        log.info("after request");
        assertThat(out).hasSize(4);
        assertThat(out.subList(0, 3)).allSatisfy(l -> assertThat(l).contains("\"correlation_id\":\"req-123\""));
        assertThat(out.get(3)).doesNotContain("correlation_id");
    }

    private void helperDeepInTheCallStack(StructuredLogger log) { log.info("deep inside"); }

    @Test
    void nestedScopeRestoresOuterContext() {
        try (var outer = CorrelationContext.open("outer")) {
            try (var inner = CorrelationContext.open("inner")) {
                assertThat(CorrelationContext.current().get().correlationId()).isEqualTo("inner");
            }
            assertThat(CorrelationContext.current().get().correlationId()).isEqualTo("outer");
        }
        assertThat(CorrelationContext.current()).isEmpty();
    }

    @Test
    void secretsAreRedactedByTheLogger() {
        List<String> out = new ArrayList<>();
        new StructuredLogger("auth", CLOCK, out::add).info("login", Map.of("password", "hunter2", "user", "alice"));
        assertThat(out.get(0)).doesNotContain("hunter2").contains("[REDACTED]").contains("alice");
    }

    @Test
    void traceparentRoundTrips() {
        String header = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        var ctx = TraceContext.parse(header).orElseThrow();
        assertThat(ctx.traceId()).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
        assertThat(ctx.spanId()).isEqualTo("00f067aa0ba902b7");
        assertThat(ctx.sampled()).isTrue();
        assertThat(ctx.format()).isEqualTo(header);
        assertThat(TraceContext.parse("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-00").get().sampled()).isFalse();
    }

    @Test
    void malformedHeadersAreRejectedNotThrown() {
        for (String bad : new String[] {null, "", "garbage", "00-short-00f067aa0ba902b7-01",
                "00-00000000000000000000000000000000-00f067aa0ba902b7-01",   // all-zero trace id
                "00-4bf92f3577b34da6a3ce929d0e0e4736-0000000000000000-01",   // all-zero span id
                "ff-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",   // forbidden version
                "00-4BF92F3577B34DA6A3CE929D0E0E4736-00f067aa0ba902b7-01",   // uppercase not allowed
                "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01-extra"})
            assertThat(TraceContext.parse(bad)).as(String.valueOf(bad)).isEmpty();
    }

    @Test
    void childKeepsTraceIdWithNewSpanId() {
        var parent = TraceContext.newRoot(rnd(1), true);
        var child = parent.child(rnd(2));
        assertThat(child.traceId()).isEqualTo(parent.traceId());
        assertThat(child.spanId()).isNotEqualTo(parent.spanId());
        assertThat(child.sampled()).isEqualTo(parent.sampled());
    }

    @Test
    void generationIsDeterministicWithSeed() {
        assertThat(TraceContext.newRoot(rnd(7), true)).isEqualTo(TraceContext.newRoot(rnd(7), true));
    }

    @Test
    void contextPropagatesAcrossServiceChain() {
        List<SimulatedService.Span> spans = new ArrayList<>();
        List<String> logs = new ArrayList<>();
        var rnd = rnd(42);
        var ledger = new SimulatedService("ledger", null, rnd, spans, CLOCK, logs::add);
        var wallet = new SimulatedService("wallet", ledger, rnd, spans, CLOCK, logs::add);
        var gateway = new SimulatedService("gateway", wallet, rnd, spans, CLOCK, logs::add);

        gateway.handle(Map.of()); // a request with no incoming context starts a new trace

        assertThat(spans).extracting(SimulatedService.Span::service).containsExactly("gateway", "wallet", "ledger");
        assertThat(spans).extracting(SimulatedService.Span::traceId).containsOnly(spans.get(0).traceId());
        assertThat(spans.get(0).parentSpanId()).isNull();
        assertThat(spans.get(1).parentSpanId()).isEqualTo(spans.get(0).spanId());
        assertThat(spans.get(2).parentSpanId()).isEqualTo(spans.get(1).spanId());
        // every log line from every service carries the same correlation id and the trace id
        assertThat(logs).hasSize(6);
        String corr = logs.get(0).split("\"correlation_id\":\"")[1].split("\"")[0];
        assertThat(logs).allSatisfy(l -> assertThat(l).contains(corr).contains(spans.get(0).traceId()));
    }
}
