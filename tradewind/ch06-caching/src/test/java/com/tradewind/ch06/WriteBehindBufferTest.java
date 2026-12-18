package com.tradewind.ch06;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class WriteBehindBufferTest {
    private final MutableClock clock = new MutableClock();
    private final List<Map<String, Integer>> batches = new ArrayList<>();

    private WriteBehindBuffer<String, Integer> buffer(int size, Duration delay) {
        return new WriteBehindBuffer<>(clock, size, delay, batches::add);
    }

    @Test
    void flushesWhenBatchSizeReached() {
        var b = buffer(3, Duration.ofMinutes(1));
        b.put("A", 1);
        b.put("B", 2);
        assertThat(batches).isEmpty();

        b.put("C", 3);
        assertThat(batches).hasSize(1);
        assertThat(batches.get(0)).containsOnlyKeys("A", "B", "C");
        assertThat(b.pendingCount()).isZero();
    }

    @Test
    void flushesWhenOldestWriteIsTooOld() {
        var b = buffer(100, Duration.ofSeconds(5));
        b.put("A", 1);
        clock.advance(Duration.ofSeconds(4));
        b.tick();
        assertThat(batches).isEmpty();

        clock.advance(Duration.ofSeconds(1));
        b.tick();
        assertThat(batches).hasSize(1);
    }

    @Test
    void repeatedWritesToOneKeyCoalesceIntoOneRow() {
        var b = buffer(100, Duration.ofMinutes(1));
        for (int i = 1; i <= 200; i++) b.put("BTC", i);
        b.flush();

        assertThat(batches).hasSize(1);
        assertThat(batches.get(0)).containsExactly(Map.entry("BTC", 200));
    }

    @Test
    void readerSeesAcknowledgedButUnflushedWrite() {
        var b = buffer(100, Duration.ofMinutes(1));
        b.put("BTC", 7);
        assertThat(b.peek("BTC")).contains(7);
        assertThat(batches).isEmpty();
    }

    @Test
    void crashLosesExactlyTheUnflushedBuffer() {
        var b = buffer(3, Duration.ofMinutes(1));
        b.put("A", 1);
        b.put("B", 2);
        b.put("C", 3); // flushed: durable
        b.put("D", 4); // acknowledged but only in memory
        b.put("E", 5);

        List<String> lost = b.crash();

        assertThat(lost).containsExactly("D", "E");           // the documented trade-off
        assertThat(lost.size()).isLessThan(3);                 // never more than one batch
        assertThat(batches).hasSize(1);                        // A,B,C survived
        assertThat(b.pendingCount()).isZero();
    }

    @Test
    void failedFlushKeepsDataForRetry() {
        var attempts = new int[1];
        var b = new WriteBehindBuffer<String, Integer>(clock, 1, Duration.ofMinutes(1), batch -> {
            if (attempts[0]++ == 0) throw new IllegalStateException("db down");
            batches.add(batch);
        });
        try {
            b.put("A", 1);
        } catch (IllegalStateException expected) {
            // sink failed
        }
        assertThat(b.pendingCount()).isEqualTo(1);

        b.flush();
        assertThat(batches).hasSize(1);
    }
}
