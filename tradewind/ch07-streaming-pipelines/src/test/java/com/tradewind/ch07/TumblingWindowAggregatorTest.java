package com.tradewind.ch07;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class TumblingWindowAggregatorTest {
    private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z"); // minute-aligned
    private int seq;

    // 1-minute windows, tolerate 10s of disorder, keep window state 30s after it fires.
    private final TumblingWindowAggregator agg =
            new TumblingWindowAggregator(Duration.ofMinutes(1), Duration.ofSeconds(10), Duration.ofSeconds(30));

    private TradeEvent trade(String symbol, String price, long qty, int secondsAfterT0) {
        return new TradeEvent("e" + seq++, symbol, new BigDecimal(price), qty, T0.plusSeconds(secondsAfterT0));
    }

    private List<TumblingWindowAggregator.Emission> feed(TradeEvent... events) {
        List<TumblingWindowAggregator.Emission> out = new ArrayList<>();
        for (TradeEvent e : events) out.addAll(agg.accept(e));
        return out;
    }

    @Test
    void outOfOrderEventsLandInTheWindowOfTheirEventTime() {
        var emitted = feed(
                trade("BTC", "100", 1, 50),
                trade("BTC", "90", 2, 10),    // arrives later but happened EARLIER
                trade("BTC", "95", 1, 65),    // minute 1
                trade("BTC", "96", 1, 75));   // watermark -> 00:01:05 >= end of minute 0 -> fires

        assertThat(emitted).hasSize(1);
        Candle c = emitted.get(0).candle();
        assertThat(emitted.get(0).correction()).isFalse();
        assertThat(c.windowStart()).isEqualTo(T0);
        assertThat(c.open()).as("open = earliest EVENT time, not first arrival").isEqualByComparingTo("90");
        assertThat(c.close()).isEqualByComparingTo("100");
        assertThat(c.high()).isEqualByComparingTo("100");
        assertThat(c.low()).isEqualByComparingTo("90");
        assertThat(c.volume()).isEqualTo(3);
        assertThat(c.tradeCount()).isEqualTo(2);
    }

    @Test
    void windowDoesNotFireUntilWatermarkPassesItsEnd() {
        var emitted = feed(trade("BTC", "100", 1, 10), trade("BTC", "101", 1, 65)); // watermark 00:00:55
        assertThat(emitted).isEmpty();
        assertThat(agg.watermark()).isEqualTo(T0.plusSeconds(55));
    }

    @Test
    void lateEventWithinAllowedLatenessCorrectsTheCandle() {
        feed(trade("BTC", "100", 1, 30), trade("BTC", "101", 1, 75)); // fires minute 0 (watermark 00:01:05)

        var emitted = feed(trade("BTC", "120", 5, 40)); // late by 25s, still inside the 30s grace

        assertThat(emitted).hasSize(1);
        assertThat(emitted.get(0).correction()).isTrue();
        assertThat(emitted.get(0).candle().high()).isEqualByComparingTo("120");
        assertThat(emitted.get(0).candle().tradeCount()).isEqualTo(2);
        assertThat(agg.sideOutput()).isEmpty();
    }

    @Test
    void lateEventBeyondAllowedLatenessGoesToSideOutput() {
        feed(trade("BTC", "100", 1, 30));
        feed(trade("BTC", "101", 1, 125)); // watermark 00:01:55 >= 00:01:30 -> minute 0 state purged
        TradeEvent straggler = trade("BTC", "999", 1, 20);

        var emitted = feed(straggler);

        assertThat(emitted).isEmpty();
        assertThat(agg.sideOutput()).containsExactly(straggler); // not silently dropped
    }

    @Test
    void lateEventForWindowThatNeverOpenedStillEmitsIfInsideGrace() {
        feed(trade("BTC", "100", 1, 140)); // watermark 00:02:10: minute 1 [00:01,00:02) is closed but within grace
        var emitted = feed(trade("BTC", "50", 3, 90)); // first-ever event of minute 1

        assertThat(emitted).hasSize(1);
        assertThat(emitted.get(0).candle().windowStart()).isEqualTo(T0.plusSeconds(60));
        assertThat(emitted.get(0).candle().volume()).isEqualTo(3);
    }

    @Test
    void symbolsHaveIndependentCandles() {
        var emitted = feed(
                trade("BTC", "100", 1, 10),
                trade("ETH", "10", 1, 20),
                trade("BTC", "110", 1, 30),
                trade("ETH", "12", 1, 80)); // pushes watermark to 00:01:10

        assertThat(emitted).extracting(e -> e.candle().symbol()).containsExactly("BTC", "ETH");
        assertThat(emitted.get(0).candle().close()).isEqualByComparingTo("110");
        assertThat(emitted.get(1).candle().close()).isEqualByComparingTo("10");
    }

    @Test
    void flushFiresEverythingStillOpen() {
        feed(trade("BTC", "100", 1, 10));
        var emitted = agg.flush();
        assertThat(emitted).hasSize(1);
        assertThat(agg.openWindowCount()).isZero();
    }

    @Test
    void stateIsPurgedSoMemoryStaysBounded() {
        for (int minute = 0; minute < 100; minute++) feed(trade("BTC", "100", 1, minute * 60 + 5));
        assertThat(agg.openWindowCount()).isLessThanOrEqualTo(3);
    }
}
