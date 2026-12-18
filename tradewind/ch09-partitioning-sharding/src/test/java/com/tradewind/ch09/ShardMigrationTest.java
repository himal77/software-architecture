package com.tradewind.ch09;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ShardMigrationTest {

    private static ConsistentHashRing ring(int n) {
        var r = new ConsistentHashRing(100);
        for (int i = 0; i < n; i++) r.addNode("shard-" + i);
        return r;
    }

    @Test
    void noWriteIsLostWhileBackfillRuns() {
        var store = new ShardedStore(ring(3));
        Map<String, Long> truth = new HashMap<>(); // what a correct system must return after cutover
        for (int i = 0; i < 1_000; i++) { store.put("acct-" + i, i); truth.put("acct-" + i, (long) i); }

        var migration = new ShardMigration(store, ring(4)); // add a 4th shard
        migration.startDualWrite();

        int step = 0;
        while (migration.backfillStep(100) > 0) {
            step++;
            // live traffic between batches: update keys the backfill already copied, keys it has
            // not reached yet, and brand-new keys
            String copied = "acct-" + (step * 10);
            String notYet = "acct-" + (999 - step);
            String fresh = "new-" + step;
            store.put(copied, 10_000 + step); truth.put(copied, 10_000L + step);
            store.put(notYet, 20_000 + step); truth.put(notYet, 20_000L + step);
            store.put(fresh, 30_000 + step); truth.put(fresh, 30_000L + step);
        }

        migration.cutover();
        assertThat(migration.phase()).isEqualTo(ShardMigration.Phase.CUT_OVER);
        truth.forEach((k, v) -> assertThat(store.get(k)).as(k).isEqualTo(v));

        // and the data really lives where the NEW router says it should
        assertThat(store.size("shard-3")).isGreaterThan(0);
    }

    @Test
    void naiveCopyWithoutDualWriteLosesConcurrentWrites() {
        var oldRouter = ring(3);
        var newRouter = ring(4);
        var store = new ShardedStore(oldRouter);
        for (int i = 0; i < 100; i++) store.put("acct-" + i, i);
        // pick a key whose owner CHANGES, otherwise old and new placement share the same shard map
        String moving = store.activeKeys().stream()
                .filter(k -> !oldRouter.shardFor(k).equals(newRouter.shardFor(k))).findFirst().orElseThrow();
        long original = store.get(moving);

        // naive: snapshot + copy, with writes still going only to the old placement
        for (String k : store.activeKeys()) store.copyIfNewer(newRouter.shardFor(k), k, store.raw(oldRouter.shardFor(k), k));
        store.put(moving, 999); // arrives after the copy

        var stale = store.raw(newRouter.shardFor(moving), moving);
        assertThat(stale.value()).as("the new placement never saw the write").isEqualTo(original).isNotEqualTo(999);
    }

    @Test
    void backfillNeverOverwritesANewerDualWrittenValue() {
        var store = new ShardedStore(ring(3));
        var target = ring(4);
        store.put("acct-1", 1);
        var staleCopy = store.raw(store.active().shardFor("acct-1"), "acct-1"); // version of value 1
        var migration = new ShardMigration(store, target);
        migration.startDualWrite();
        store.put("acct-1", 2); // dual-written: target now holds the newer version

        // A slow/retried backfill worker arrives late carrying the OLD copy: it must be ignored.
        store.copyIfNewer(target.shardFor("acct-1"), "acct-1", staleCopy);
        assertThat(store.raw(target.shardFor("acct-1"), "acct-1").value()).isEqualTo(2);

        migration.backfillStep(10);
        assertThat(migration.verify()).isEmpty();
        migration.cutover();
        assertThat(store.get("acct-1")).isEqualTo(2);
    }

    @Test
    void phasesMustRunInOrder() {
        var store = new ShardedStore(ring(2));
        store.put("a", 1);
        var m = new ShardMigration(store, ring(3));
        assertThatThrownBy(() -> m.backfillStep(10)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(m::cutover).isInstanceOf(IllegalStateException.class);
        m.startDualWrite();
        assertThatThrownBy(m::cutover).as("backfill not finished").isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(m::startDualWrite).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void verifyDetectsAMissingCopy() {
        var store = new ShardedStore(ring(2));
        for (int i = 0; i < 50; i++) store.put("k" + i, i);
        var m = new ShardMigration(store, ring(3));
        m.startDualWrite();
        m.backfillStep(10); // only 10 of 50 copied
        assertThat(m.verify()).isNotEmpty();
    }
}
