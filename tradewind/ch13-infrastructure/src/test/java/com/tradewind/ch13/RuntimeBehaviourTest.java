package com.tradewind.ch13;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class RuntimeBehaviourTest {

    /** Clock that only moves when the test's fake sleeper moves it. */
    static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-01-01T00:00:00Z");
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
        void advance(Duration d) { now = now.plus(d); }
    }

    // ---- HealthEndpoint ----

    @Test
    void probesAnswerDifferentQuestions() {
        var h = new HealthEndpoint();
        AtomicBoolean dbUp = new AtomicBoolean(true);
        h.registerDependency("db", dbUp::get);

        assertThat(h.handle("/startupz").status()).isEqualTo(503);
        assertThat(h.handle("/livez").status()).isEqualTo(200);   // alive while booting
        assertThat(h.handle("/readyz").status()).isEqualTo(503);

        h.markStarted();
        assertThat(h.handle("/startupz").status()).isEqualTo(200);
        assertThat(h.handle("/readyz").status()).isEqualTo(200);
    }

    @Test
    void dependencyOutageMakesPodUnreadyButStillLive() {
        var h = new HealthEndpoint();
        h.markStarted();
        h.registerDependency("db", () -> false);
        assertThat(h.handle("/readyz")).satisfies(r -> {
            assertThat(r.status()).isEqualTo(503);
            assertThat(r.body()).contains("db");
        });
        // Restarting would not bring the database back, so liveness must stay green.
        assertThat(h.handle("/livez").status()).isEqualTo(200);
    }

    @Test
    void throwingDependencyCheckCountsAsNotReady() {
        var h = new HealthEndpoint();
        h.markStarted();
        h.registerDependency("cache", () -> { throw new IllegalStateException("boom"); });
        assertThat(h.isReady()).isFalse();
    }

    @Test
    void shutdownFlipsReadinessNotLiveness() {
        var h = new HealthEndpoint();
        h.markStarted();
        h.beginShutdown();
        assertThat(h.handle("/readyz").status()).isEqualTo(503);
        assertThat(h.handle("/livez").status()).isEqualTo(200);
        assertThat(h.handle("/nope").status()).isEqualTo(404);
    }

    @Test
    void brokenProcessFailsLiveness() {
        var h = new HealthEndpoint();
        h.markBroken();
        assertThat(h.handle("/livez").status()).isEqualTo(503);
    }

    // ---- GracefulShutdown ----

    @Test
    void drainsInFlightRequestsThenExitsCleanly() {
        var clock = new MutableClock();
        var health = new HealthEndpoint();
        health.markStarted();
        var events = new java.util.ArrayList<String>();
        GracefulShutdown[] holder = new GracefulShutdown[1];
        // Fake sleeper advances the clock; after the drain delay one in-flight request finishes during the wait.
        Consumer<Duration> onSleep = d -> {
            clock.advance(d);
            if (clock.instant().equals(Instant.parse("2026-01-01T00:00:12Z"))) holder[0].requestFinished();
        };
        holder[0] = new GracefulShutdown(health, clock, onSleep::accept, Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ofSeconds(1));
        assertThat(holder[0].requestStarted()).isTrue();

        var result = holder[0].shutdown();

        assertThat(result.drainedCleanly()).isTrue();
        assertThat(result.events()).containsExactly("readiness=false", "drain-delay-elapsed", "stopped-accepting", "drained");
        assertThat(health.isReady()).isFalse();
        assertThat(holder[0].inFlight()).isZero();
    }

    @Test
    void keepsAcceptingDuringDrainDelayThenRefuses() {
        var clock = new MutableClock();
        var health = new HealthEndpoint();
        boolean[] acceptedDuringDrain = new boolean[1];
        GracefulShutdown[] holder = new GracefulShutdown[1];
        holder[0] = new GracefulShutdown(health, clock, d -> {
            // we are inside the drain delay: load balancers may still route here
            if (d.equals(Duration.ofSeconds(10))) { acceptedDuringDrain[0] = holder[0].requestStarted(); holder[0].requestFinished(); }
            clock.advance(d);
        }, Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ofSeconds(1));

        holder[0].shutdown();

        assertThat(acceptedDuringDrain[0]).isTrue();
        assertThat(holder[0].requestStarted()).isFalse();
    }

    @Test
    void givesUpAtTheDeadlineAndReportsAbandonedRequests() {
        var clock = new MutableClock();
        var gs = new GracefulShutdown(new HealthEndpoint(), clock, clock::advance, Duration.ofSeconds(5),
                Duration.ofSeconds(20), Duration.ofSeconds(1));
        gs.requestStarted();
        gs.requestStarted(); // never finish

        var result = gs.shutdown();

        assertThat(result.drainedCleanly()).isFalse();
        assertThat(result.abandonedRequests()).isEqualTo(2);
        assertThat(clock.instant()).isEqualTo(Instant.parse("2026-01-01T00:00:25Z")); // 5s drain + 20s wait, not longer
    }

    // ---- TwelveFactorConfig ----

    @Test
    void loadsTypedValuesWithDefaults() {
        var cfg = TwelveFactorConfig.from(Map.of("DB_URL", "jdbc:x", "DB_PASSWORD", "pw"));
        assertThat(cfg.port()).isEqualTo(8080);
        assertThat(cfg.logLevel()).isEqualTo("INFO");
        assertThat(cfg.shutdownDrain()).isEqualTo(Duration.ofSeconds(10));
        var overridden = TwelveFactorConfig.from(Map.of("DB_URL", "u", "DB_PASSWORD", "p", "PORT", "9090"));
        assertThat(overridden.port()).isEqualTo(9090);
    }

    @Test
    void failsFastAndReportsEveryProblemAtOnce() {
        assertThatThrownBy(() -> TwelveFactorConfig.from(Map.of("PORT", "abc")))
                .isInstanceOfSatisfying(TwelveFactorConfig.ConfigException.class, e ->
                        assertThat(e.problems()).containsExactlyInAnyOrder(
                                "DB_URL is required", "DB_PASSWORD is required", "PORT must be an integer"));
    }

    @Test
    void secretNeverAppearsInToStringOrErrors() {
        var cfg = TwelveFactorConfig.from(Map.of("DB_URL", "jdbc:x", "DB_PASSWORD", "s3cr3t-value"));
        assertThat(cfg.toString()).doesNotContain("s3cr3t-value");
        assertThat(cfg.dbPassword().reveal()).isEqualTo("s3cr3t-value");
        assertThatThrownBy(() -> TwelveFactorConfig.from(Map.of("DB_URL", "u", "DB_PASSWORD", "s3cr3t-value", "PORT", "99999")))
                .hasMessageContaining("PORT out of range").hasMessageNotContaining("s3cr3t-value");
    }

    // ---- CanaryAnalyzer ----

    private final CanaryAnalyzer analyzer = new CanaryAnalyzer(1000, 1.5, 0.001);

    @Test
    void tooFewSamplesMeansWaitNotPromote() {
        assertThat(analyzer.analyze(10, 10_000, 0, 12).decision()).isEqualTo(CanaryAnalyzer.Decision.WAIT);
    }

    @Test
    void healthyCanaryIsPromoted() {
        // baseline 0.5% errors, canary 0.55%: inside 0.5%*1.5 + 0.1%
        assertThat(analyzer.analyze(50, 10_000, 11, 2_000).decision()).isEqualTo(CanaryAnalyzer.Decision.PROMOTE);
    }

    @Test
    void regressedCanaryIsRolledBack() {
        // canary 3% vs baseline 0.5%
        var v = analyzer.analyze(50, 10_000, 60, 2_000);
        assertThat(v.decision()).isEqualTo(CanaryAnalyzer.Decision.ROLLBACK);
        assertThat(v.reason()).contains("exceeds allowed");
    }

    @Test
    void sharedOutageDoesNotBlameTheCanary() {
        // downstream outage: both versions at ~20% errors. A fixed 1% threshold would roll back; the baseline comparison does not.
        assertThat(analyzer.analyze(2_000, 10_000, 400, 2_000).decision()).isEqualTo(CanaryAnalyzer.Decision.PROMOTE);
    }

    @Test
    void zeroErrorBaselineStillAllowsTinyNoise() {
        assertThat(analyzer.analyze(0, 10_000, 1, 2_000).decision()).isEqualTo(CanaryAnalyzer.Decision.PROMOTE);
        assertThat(analyzer.analyze(0, 10_000, 10, 2_000).decision()).isEqualTo(CanaryAnalyzer.Decision.ROLLBACK);
    }
}
