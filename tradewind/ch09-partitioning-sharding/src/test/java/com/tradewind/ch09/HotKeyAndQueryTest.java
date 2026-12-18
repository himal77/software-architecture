package com.tradewind.ch09;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

class HotKeyAndQueryTest {

    private static final String HOT = "fee-wallet";

    /** 50% of 20k writes target one key; the rest spread over 1,000 normal keys. Seeded = reproducible. */
    private static List<String> skewedTraffic() {
        Random rnd = new Random(42);
        List<String> w = new ArrayList<>();
        for (int i = 0; i < 20_000; i++) w.add(rnd.nextBoolean() ? HOT : "acct-" + rnd.nextInt(1_000));
        return w;
    }

    private static ConsistentHashRing ring4() {
        var r = new ConsistentHashRing(100);
        for (int i = 0; i < 4; i++) r.addNode("shard-" + i);
        return r;
    }

    private static double maxShardShare(Map<String, Long> perShard) {
        long total = perShard.values().stream().mapToLong(Long::longValue).sum();
        return (double) Collections.max(perShard.values()) / total;
    }

    @Test
    void detectorFlagsOnlyTheDominantKey() {
        var d = new HotKeyDetector(0.10, 1_000);
        skewedTraffic().forEach(d::record);
        assertThat(d.hotKeys()).containsExactly(HOT);
    }

    @Test
    void detectorStaysQuietBelowMinimumSampleSize() {
        var d = new HotKeyDetector(0.10, 1_000);
        d.record(HOT);
        assertThat(d.hotKeys()).isEmpty();
    }

    @Test
    void splittingSpreadsHotWritesAndFanInStillSumsCorrectly() {
        List<String> traffic = skewedTraffic();
        long hotWrites = traffic.stream().filter(HOT::equals).count();

        // Baseline: the hot key pins >= 50% of all writes on a single shard.
        var ring = ring4();
        Map<String, Long> plain = new HashMap<>();
        traffic.forEach(k -> plain.merge(ring.shardFor(k), 1L, Long::sum));
        assertThat(maxShardShare(plain)).isGreaterThan(0.50);

        // With splitting into 32 physical keys, no shard carries more than ~a third.
        Random suffixes = new Random(7);
        var splitter = new KeySplitter(32, () -> suffixes.nextInt(32));
        Map<String, Long> perShard = new HashMap<>();
        Map<String, Long> counters = new HashMap<>(); // physical key -> count
        for (String k : traffic) {
            String physical = k.equals(HOT) ? splitter.writeKey(k) : k;
            counters.merge(physical, 1L, Long::sum);
            perShard.merge(ring.shardFor(physical), 1L, Long::sum);
        }
        assertThat(maxShardShare(perShard)).isLessThan(0.36);

        // Reads fan in over all 32 sub-keys and recover the exact total.
        assertThat(splitter.sum(HOT, k -> counters.getOrDefault(k, 0L))).isEqualTo(hotWrites);
    }

    @Test
    void splitterRejectsOutOfRangeSuffix() {
        var s = new KeySplitter(4, () -> 9);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> s.writeKey("k"))
                .isInstanceOf(IllegalStateException.class);
    }

    /** A shard is a map; it answers "top N" locally. Wrapper counts rows it shipped back. */
    private static final class MapShard implements ScatterGatherQuery.ShardView {
        final Map<String, Long> balances = new HashMap<>();
        int rowsReturned = 0;

        @Override public List<ScatterGatherQuery.Entry> topN(int n) {
            var rows = balances.entrySet().stream()
                    .map(e -> new ScatterGatherQuery.Entry(e.getKey(), e.getValue()))
                    .sorted(ScatterGatherQuery.ORDER).limit(n).toList();
            rowsReturned += rows.size();
            return rows;
        }
    }

    @Test
    void scatterGatherTopNEqualsTheSingleNodeAnswer() {
        var router = ring4();
        Map<String, MapShard> shards = new HashMap<>();
        for (String s : router.nodes()) shards.put(s, new MapShard());
        Map<String, Long> single = new HashMap<>();

        Random rnd = new Random(2024);
        for (int i = 0; i < 5_000; i++) {
            String key = "acct-" + i;
            long balance = rnd.nextInt(1_000); // plenty of ties, to exercise the tie-break
            shards.get(router.shardFor(key)).balances.put(key, balance);
            single.put(key, balance);
        }

        List<ScatterGatherQuery.Entry> expected = single.entrySet().stream()
                .map(e -> new ScatterGatherQuery.Entry(e.getKey(), e.getValue()))
                .sorted(ScatterGatherQuery.ORDER).limit(10).toList();

        List<ScatterGatherQuery.Entry> actual = ScatterGatherQuery.topN(List.copyOf(shards.values()), 10);

        assertThat(actual).isEqualTo(expected);
        // Limit pushdown: no shard shipped more than N rows, however many it holds.
        shards.values().forEach(s -> assertThat(s.rowsReturned).isLessThanOrEqualTo(10));
    }
}
