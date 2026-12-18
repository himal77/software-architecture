package com.tradewind.ch12;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

class MetricsTest {

    @Test
    void percentileFallsInsideTheBucketThatHoldsTheTrueValue() {
        var h = new Histogram(10, 50, 100, 250, 500, 1000);
        for (int ms = 1; ms <= 1000; ms++) h.observe(ms); // uniform 1..1000, true p95 = 950, p50 = 500
        // The estimate can only be as precise as the bucket width: it must lie within the bucket of the true value.
        assertThat(h.percentile(0.95)).isBetween(500.0, 1000.0);
        assertThat(h.percentile(0.50)).isBetween(250.0, 500.0);
        assertThat(h.percentile(0.99)).isBetween(500.0, 1000.0);
        assertThat(h.percentile(0.5)).isLessThan(h.percentile(0.95));
    }

    @Test
    void interpolatesLinearlyInsideABucket() {
        var h = new Histogram(100, 200);
        for (int i = 0; i < 100; i++) h.observe(150); // all in (100,200]
        assertThat(h.percentile(0.5)).isEqualTo(150.0); // halfway through the bucket
    }

    @Test
    void valuesBeyondLastBucketAreCappedNotInvented() {
        var h = new Histogram(10, 20);
        for (int i = 0; i < 10; i++) h.observe(5000);
        assertThat(h.percentile(0.99)).isEqualTo(20.0);
    }

    @Test
    void averageHidesTheTailThatPercentilesReveal() {
        var h = new Histogram(10, 100, 1000, 10000);
        for (int i = 0; i < 98; i++) h.observe(5);
        h.observe(5000);
        h.observe(5000);
        double mean = h.sum() / h.count();
        assertThat(mean).isLessThan(110);                       // looks healthy
        assertThat(h.percentile(0.99)).isGreaterThan(1000);     // 2% of users wait seconds
    }

    @Test
    void rejectsUnsortedBuckets() {
        assertThatThrownBy(() -> new Histogram(10, 5)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void counterCannotDecrease() {
        assertThatThrownBy(() -> new Counter().inc(-1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void prometheusTextFormatHasHelpTypeAndCumulativeBuckets() {
        var r = new MetricsRegistry(100);
        r.counter("http_requests_total", "Total requests", Map.of("route", "/orders", "status", "200")).inc(3);
        r.gauge("queue_depth", "Pending orders", Map.of()).set(7);
        var h = r.histogram("http_request_duration_seconds", "Latency", Map.of("route", "/orders"), 0.1, 0.5);
        h.observe(0.05);
        h.observe(0.3);
        h.observe(2.0);

        String out = PrometheusExporter.export(r);

        assertThat(out).contains("# HELP http_requests_total Total requests\n# TYPE http_requests_total counter\n");
        assertThat(out).contains("http_requests_total{route=\"/orders\",status=\"200\"} 3\n");
        assertThat(out).contains("queue_depth 7\n");
        assertThat(out).contains("# TYPE http_request_duration_seconds histogram");
        assertThat(out).contains("http_request_duration_seconds_bucket{route=\"/orders\",le=\"0.1\"} 1\n");
        assertThat(out).contains("http_request_duration_seconds_bucket{route=\"/orders\",le=\"0.5\"} 2\n"); // cumulative
        assertThat(out).contains("http_request_duration_seconds_bucket{route=\"/orders\",le=\"+Inf\"} 3\n");
        assertThat(out).contains("http_request_duration_seconds_count{route=\"/orders\"} 3\n");
    }

    @Test
    void labelValuesAreEscaped() {
        var r = new MetricsRegistry(10);
        r.counter("c", "h", Map.of("path", "a\"b\nc")).inc();
        assertThat(PrometheusExporter.export(r)).contains("c{path=\"a\\\"b\\nc\"} 1");
    }

    @Test
    void cardinalityGuardTripsAfterTheSeriesLimit() {
        var r = new MetricsRegistry(3);
        for (String route : new String[] {"/a", "/b", "/c"}) r.counter("req", "h", Map.of("route", route)).inc();
        r.counter("req", "h", Map.of("route", "/a")).inc(); // existing series is fine
        assertThatThrownBy(() -> r.counter("req", "h", Map.of("route", "/d")))
                .isInstanceOf(CardinalityExceededException.class).hasMessageContaining("limit 3");
        assertThat(r.seriesCount("req")).isEqualTo(3);
    }

    @Test
    void obviouslyUnboundedLabelNamesAreRefusedImmediately() {
        var r = new MetricsRegistry(1000);
        assertThatThrownBy(() -> r.counter("req", "h", Map.of("user_id", "42")))
                .isInstanceOf(CardinalityExceededException.class).hasMessageContaining("user_id");
    }

    @Test
    void labelOrderDoesNotCreateNewSeries() {
        var r = new MetricsRegistry(10);
        r.counter("c", "h", Map.of("a", "1", "b", "2")).inc();
        r.counter("c", "h", new java.util.LinkedHashMap<>(Map.of("b", "2", "a", "1"))).inc();
        assertThat(r.seriesCount("c")).isEqualTo(1);
    }
}
