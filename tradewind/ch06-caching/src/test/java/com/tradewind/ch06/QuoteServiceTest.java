package com.tradewind.ch06;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class QuoteServiceTest {
    private final MutableClock clock = new MutableClock();
    private final AtomicInteger upstreamCalls = new AtomicInteger();
    private final AtomicInteger price = new AtomicInteger(100);
    private final AtomicBoolean upstreamDown = new AtomicBoolean(false);
    /** Background work is queued and run by the test, so "when does the refresh happen" is not a race. */
    private final Queue<Runnable> backgroundJobs = new ArrayDeque<>();
    private final Executor manual = backgroundJobs::add;

    private QuoteService service() {
        return new QuoteService(clock, Duration.ofSeconds(2), Duration.ofSeconds(10), symbol -> {
            upstreamCalls.incrementAndGet();
            if (upstreamDown.get()) throw new IllegalStateException("feed down");
            return Optional.of(new Quote(symbol, BigDecimal.valueOf(price.get()), clock.instant()));
        }, manual);
    }

    private void runBackground() {
        Runnable r;
        while ((r = backgroundJobs.poll()) != null) r.run();
    }

    @Test
    void freshQuoteIsServedWithoutTouchingUpstream() {
        var s = service();
        s.quote("BTC");
        clock.advance(Duration.ofSeconds(1));
        s.quote("BTC");
        assertThat(upstreamCalls).hasValue(1);
        assertThat(backgroundJobs).isEmpty();
    }

    @Test
    void staleQuoteIsServedInstantlyAndRefreshedInBackground() {
        var s = service();
        s.quote("BTC");
        price.set(105);
        clock.advance(Duration.ofSeconds(5)); // stale window

        Quote served = s.quote("BTC").orElseThrow();
        assertThat(served.price()).as("caller got the OLD price without waiting").isEqualByComparingTo("100");
        assertThat(upstreamCalls).as("no upstream call on the caller's thread").hasValue(1);
        assertThat(backgroundJobs).hasSize(1);

        runBackground();
        assertThat(s.quote("BTC").orElseThrow().price()).isEqualByComparingTo("105");
    }

    @Test
    void manyStaleReadsScheduleOnlyOneRefresh() {
        var s = service();
        s.quote("BTC");
        clock.advance(Duration.ofSeconds(5));
        for (int i = 0; i < 50; i++) s.quote("BTC");
        assertThat(backgroundJobs).hasSize(1);
    }

    @Test
    void tooOldQuoteForcesSynchronousLoad() {
        var s = service();
        s.quote("BTC");
        price.set(110);
        clock.advance(Duration.ofSeconds(12)); // beyond fresh + stale

        assertThat(s.quote("BTC").orElseThrow().price()).isEqualByComparingTo("110");
        assertThat(backgroundJobs).isEmpty();
    }

    @Test
    void failedBackgroundRefreshKeepsServingStaleQuote() {
        var s = service();
        s.quote("BTC");
        clock.advance(Duration.ofSeconds(5));
        upstreamDown.set(true);

        s.quote("BTC");
        runBackground(); // refresh throws; must be swallowed

        assertThat(s.quote("BTC").orElseThrow().price()).isEqualByComparingTo("100");
    }
}
