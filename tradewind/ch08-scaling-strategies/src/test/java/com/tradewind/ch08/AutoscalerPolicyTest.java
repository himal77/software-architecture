package com.tradewind.ch08;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AutoscalerPolicyTest {

    /** Hand-driven clock so "5 minutes later" costs nothing and never flakes. */
    static final class FakeClock extends Clock {
        private Instant now = Instant.parse("2026-01-01T00:00:00Z");
        void advance(Duration d) { now = now.plus(d); }
        @Override public Instant instant() { return now; }
        @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
    }

    private FakeClock clock;
    private AutoscalerPolicy policy;

    @BeforeEach
    void setUp() {
        clock = new FakeClock();
        // target 60% CPU, 2..20 replicas, 5 minute scale-down window, 10% tolerance
        policy = new AutoscalerPolicy(60, 2, 20, Duration.ofMinutes(5), 0.10, clock);
    }

    @Test
    void formulaIsCeilOfCurrentTimesMetricOverTarget() {
        assertThat(policy.evaluate(4, 120)).isEqualTo(8);   // 4 * 2.0
        clock.advance(Duration.ofMinutes(1));
        assertThat(policy.evaluate(8, 90)).isEqualTo(12);   // 8 * 1.5
        clock.advance(Duration.ofMinutes(1));
        assertThat(policy.evaluate(12, 65)).isEqualTo(12);  // inside tolerance: no change
    }

    @Test
    void scalesUpImmediately() {
        assertThat(policy.evaluate(3, 180)).isEqualTo(9);
    }

    @Test
    void scaleUpIsCappedAtMax() {
        assertThat(policy.evaluate(10, 600)).isEqualTo(20);
    }

    @Test
    void scaleDownNeverGoesBelowMin() {
        clock.advance(Duration.ofMinutes(10));
        assertThat(policy.evaluate(3, 1)).isEqualTo(2);
    }

    @Test
    void scalesDownOnlyAfterTheStabilisationWindow() {
        assertThat(policy.evaluate(4, 120)).isEqualTo(8);  // spike at t0

        clock.advance(Duration.ofMinutes(1));
        // load fell: desired would be 4, but the spike at t0 is still inside the window
        assertThat(policy.evaluate(8, 30)).isEqualTo(8);

        clock.advance(Duration.ofMinutes(3));
        assertThat(policy.evaluate(8, 30)).isEqualTo(8);   // t+4m: still within 5 minutes of the spike

        clock.advance(Duration.ofMinutes(2));
        assertThat(policy.evaluate(8, 30)).isEqualTo(4);   // t+6m: spike left the window
    }

    @Test
    void oscillatingLoadDoesNotFlap() {
        int replicas = policy.evaluate(8, 120) ; // 16
        assertThat(replicas).isEqualTo(16);
        int min = replicas;
        for (int minute = 1; minute <= 4; minute++) {
            clock.advance(Duration.ofMinutes(1));
            double metric = (minute % 2 == 0) ? 120 : 20; // alternating spike / lull
            replicas = policy.evaluate(replicas, metric);
            min = Math.min(min, replicas);
        }
        assertThat(min).as("capacity never dropped during the lulls").isGreaterThanOrEqualTo(16);
    }
}
