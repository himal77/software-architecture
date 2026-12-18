package com.tradewind.ch07;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class IdempotentConsumerTest {

    @Test
    void redeliveryIsHarmless() {
        List<String> effects = new ArrayList<>();
        var consumer = new IdempotentConsumer<String>(s -> s, effects::add);

        assertThat(consumer.handle("trade-1")).isTrue();
        assertThat(consumer.handle("trade-2")).isTrue();
        assertThat(consumer.handle("trade-1")).as("duplicate").isFalse();

        assertThat(effects).containsExactly("trade-1", "trade-2");
        assertThat(consumer.duplicatesSkipped()).isEqualTo(1);
    }

    @Test
    void failedEffectIsNotRememberedSoRetryStillRuns() {
        int[] calls = {0};
        var consumer = new IdempotentConsumer<String>(s -> s, s -> {
            if (calls[0]++ == 0) throw new IllegalStateException("db down");
        });

        assertThatThrownBy(() -> consumer.handle("trade-1")).isInstanceOf(IllegalStateException.class);
        assertThat(consumer.handle("trade-1")).as("retry must not be mistaken for a duplicate").isTrue();
        assertThat(calls[0]).isEqualTo(2);
    }

    @Test
    void crashRedeliveryFromTheGroupIsAbsorbed() {
        // At-least-once delivery (from ConsumerGroup) + idempotent consumer = exactly-once EFFECT.
        var log = new PartitionedLog<String>(1);
        for (int i = 0; i < 4; i++) log.append("BTC", "trade-" + i);
        var group = new ConsumerGroup<>(log);
        List<String> ledger = new ArrayList<>();
        var consumer = new IdempotentConsumer<String>(s -> s, ledger::add);

        group.join("A");
        group.poll("A", 10).forEach(r -> consumer.handle(r.value())); // processed...
        group.crash("A");                                              // ...but never committed
        group.join("B");
        group.poll("B", 10).forEach(r -> consumer.handle(r.value())); // redelivered

        assertThat(ledger).containsExactly("trade-0", "trade-1", "trade-2", "trade-3");
        assertThat(consumer.duplicatesSkipped()).isEqualTo(4);
    }
}
