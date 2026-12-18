package com.tradewind.ch09;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PlacementTest {

    private static final List<String> KEYS = ShardMetrics.syntheticKeys(100_000);

    private static ConsistentHashRing ring(int nodes, int vnodes) {
        var r = new ConsistentHashRing(vnodes);
        for (int i = 0; i < nodes; i++) r.addNode("shard-" + i);
        return r;
    }

    @Test
    void hashModMovesAlmostEveryKeyWhenShardCountChanges() {
        Map<String, String> before = ShardMetrics.snapshot(new HashModShardRouter(10), KEYS);
        double moved = ShardMetrics.movedFraction(before, new HashModShardRouter(11));
        // theory: only 10/110 residues agree, so ~91% of keys move
        assertThat(moved).isGreaterThan(0.85);
    }

    @Test
    void consistentRingMovesAboutOneOverNPlusOneWhenANodeIsAdded() {
        var ring = ring(10, 200);
        Map<String, String> before = ShardMetrics.snapshot(ring, KEYS);
        ring.addNode("shard-10");
        double moved = ShardMetrics.movedFraction(before, ring);
        assertThat(moved).isBetween(0.04, 0.20); // ideal 1/11 = 9.1%

        // and every moved key moved TO the new node: existing nodes never exchange keys among themselves
        for (var e : before.entrySet()) {
            String now = ring.shardFor(e.getKey());
            if (!now.equals(e.getValue())) assertThat(now).isEqualTo("shard-10");
        }
    }

    @Test
    void removingANodeOnlyMovesThatNodesKeys() {
        var ring = ring(10, 100);
        Map<String, String> before = ShardMetrics.snapshot(ring, KEYS);
        ring.removeNode("shard-3");
        for (var e : before.entrySet()) {
            String now = ring.shardFor(e.getKey());
            if (!e.getValue().equals("shard-3")) assertThat(now).isEqualTo(e.getValue());
            else assertThat(now).isNotEqualTo("shard-3");
        }
    }

    @Test
    void virtualNodesTightenTheLoadSpread() {
        double sd1 = spread(1);
        double sd10 = spread(10);
        double sd100 = spread(100);
        double sd500 = spread(500);
        assertThat(sd1).isGreaterThan(sd10);
        assertThat(sd10).isGreaterThan(sd100);
        assertThat(sd100).isGreaterThan(sd500);
        assertThat(sd500).isLessThan(0.10);  // within ~10% of the mean
        assertThat(sd1).isGreaterThan(0.25); // one point per node is badly lopsided
    }

    private double spread(int vnodes) {
        return ShardMetrics.relativeStdDev(ShardMetrics.load(ring(10, vnodes), KEYS).values());
    }

    @Test
    void replicaSetHasDistinctPhysicalNodesStartingWithTheOwner() {
        var ring = ring(5, 50);
        for (int i = 0; i < 500; i++) {
            String key = "acct-" + i;
            List<String> reps = ring.replicasFor(key, 3);
            assertThat(reps).hasSize(3).doesNotHaveDuplicates();
            assertThat(reps.get(0)).isEqualTo(ring.shardFor(key));
        }
    }

    @Test
    void replicaSetIsCappedByClusterSize() {
        assertThat(ring(2, 10).replicasFor("x", 3)).hasSize(2);
    }

    @Test
    void rangeRouterKeepsScansLocalButConcentratesNewWrites() {
        var r = new RangeShardRouter("s0").split(1_000, "s1").split(2_000, "s2");
        assertThat(r.shardFor(999L)).isEqualTo("s0");
        assertThat(r.shardFor(1_000L)).isEqualTo("s1");
        assertThat(r.shardFor(1_999L)).isEqualTo("s1");
        assertThat(r.shardFor("5000")).isEqualTo("s2");
        // ids 2000..2999 are "the newest orders": with monotonic ids every one lands on s2 = a hot spot
        for (long id = 2_000; id < 3_000; id++) assertThat(r.shardFor(id)).isEqualTo("s2");
        // rebalancing = splitting the hot range, moving only ids >= 2500
        r.split(2_500, "s3");
        assertThat(r.shardFor(2_499L)).isEqualTo("s2");
        assertThat(r.shardFor(2_500L)).isEqualTo("s3");
    }

    @Test
    void directoryRouterMovesOneTenantWithoutDisturbingOthers() {
        var fallback = new HashModShardRouter(4);
        var dir = new DirectoryShardRouter(fallback);
        Map<String, String> before = ShardMetrics.snapshot(dir, KEYS.subList(0, 5_000));

        dir.move("acct-42", "whale-shard");

        assertThat(dir.shardFor("acct-42")).isEqualTo("whale-shard");
        assertThat(ShardMetrics.movedFraction(before, dir)).isEqualTo(1.0 / 5_000);
        assertThat(dir.overrideCount()).isEqualTo(1); // directory stores only the exceptions
    }
}
