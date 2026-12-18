package com.tradewind.ch07;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** End to end: producer -> partitioned log -> consumer group -> idempotent consumer -> candles. */
class TradePipelineTest {
    private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");

    private static TradeEvent trade(int n, String price, long qty, int sec) {
        return new TradeEvent("t" + n, "BTC-EUR", new BigDecimal(price), qty, T0.plusSeconds(sec));
    }

    @Test
    void crashAndRedeliveryDoNotDoubleCountVolumeInTheCandle() {
        var log = new PartitionedLog<TradeEvent>(3);
        var all = List.of(trade(1, "100", 2, 5), trade(2, "101", 3, 20), trade(3, "99", 5, 40), trade(4, "102", 1, 70));
        all.forEach(t -> log.append(t.symbol(), t)); // key = symbol => all BTC trades share a partition, in order

        var group = new ConsumerGroup<>(log);
        var agg = new TumblingWindowAggregator(Duration.ofMinutes(1), Duration.ofSeconds(5), Duration.ofSeconds(30));
        List<TumblingWindowAggregator.Emission> emitted = new ArrayList<>();
        var consumer = new IdempotentConsumer<TradeEvent>(TradeEvent::eventId, t -> emitted.addAll(agg.accept(t)));

        group.join("worker-1");
        group.poll("worker-1", 100).forEach(r -> consumer.handle(r.value()));
        group.crash("worker-1"); // died before commit
        group.join("worker-2");
        group.poll("worker-2", 100).forEach(r -> consumer.handle(r.value())); // whole batch redelivered
        group.commit("worker-2");
        emitted.addAll(agg.flush());

        assertThat(group.lag()).isZero();
        assertThat(consumer.duplicatesSkipped()).isEqualTo(4);
        Candle minute0 = emitted.get(0).candle();
        assertThat(minute0.volume()).as("2+3+5, counted once").isEqualTo(10);
        assertThat(minute0.open()).isEqualByComparingTo("100");
        assertThat(minute0.close()).isEqualByComparingTo("99");
    }
}
