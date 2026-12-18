package com.tradewind.ch07;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PartitionedLogTest {

    @Test
    void sameKeyAlwaysGoesToSamePartition() {
        var log = new PartitionedLog<String>(8);
        Set<Integer> partitions = new HashSet<>();
        for (int i = 0; i < 100; i++) partitions.add(log.append("BTC-EUR", "e" + i).partition());
        assertThat(partitions).hasSize(1);
    }

    @Test
    void perKeyOrderIsPreservedEvenWhenKeysInterleave() {
        var log = new PartitionedLog<Integer>(4);
        String[] keys = {"BTC", "ETH", "SOL", "ADA", "DOT"};
        for (int i = 0; i < 500; i++) log.append(keys[i % keys.length], i);

        for (String key : keys) {
            int p = log.partitionFor(key);
            List<Integer> seen = new ArrayList<>();
            for (LogRecord<Integer> r : log.read(p, 0, 1_000)) if (r.key().equals(key)) seen.add(r.value());
            assertThat(seen).as("values for " + key).isSorted();
            assertThat(seen).hasSize(100);
        }
    }

    @Test
    void offsetsAreGapFreePerPartition() {
        var log = new PartitionedLog<Integer>(3);
        for (int i = 0; i < 90; i++) log.append("k" + i, i);
        for (int p = 0; p < 3; p++) {
            List<LogRecord<Integer>> all = log.read(p, 0, 1_000);
            for (int i = 0; i < all.size(); i++) assertThat(all.get(i).offset()).isEqualTo(i);
            assertThat(log.endOffset(p)).isEqualTo(all.size());
        }
    }

    @Test
    void manyKeysSpreadAcrossPartitions() {
        var log = new PartitionedLog<Integer>(4);
        for (int i = 0; i < 400; i++) log.append("account-" + i, i);
        for (int p = 0; p < 4; p++) assertThat(log.endOffset(p)).isGreaterThan(0);
    }

    @Test
    void negativeHashCodeStillMapsToValidPartition() {
        String key = "polygenelubricants"; // famous: hashCode() == Integer.MIN_VALUE
        assertThat(key.hashCode()).isEqualTo(Integer.MIN_VALUE);
        assertThat(new PartitionedLog<String>(7).partitionFor(key)).isBetween(0, 6);
    }

    @Test
    void readDoesNotConsumeAndHonoursOffsets() {
        var log = new PartitionedLog<Integer>(1);
        for (int i = 0; i < 5; i++) log.append("k", i);

        assertThat(log.read(0, 2, 10)).extracting(LogRecord::value).containsExactly(2, 3, 4);
        assertThat(log.read(0, 2, 10)).hasSize(3); // reading again returns the same: it is a log, not a queue
        assertThat(log.read(0, 99, 10)).isEmpty();
    }

    @Test
    void needsAtLeastOnePartition() {
        assertThatThrownBy(() -> new PartitionedLog<String>(0)).isInstanceOf(IllegalArgumentException.class);
    }
}
