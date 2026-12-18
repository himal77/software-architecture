package com.tradewind.ch09;

import java.util.ArrayList;
import java.util.List;

/**
 * Online resharding in the standard four steps, enforced in order:
 * <ol>
 *   <li><b>Dual-write</b>: every new write goes to the old AND the new placement. Started FIRST, so
 *       nothing written from now on can be missed by the copy.</li>
 *   <li><b>Backfill</b>: copy the pre-existing data in small batches (the system keeps serving
 *       traffic between batches). Copy-if-newer means a stale copy never clobbers a fresh dual write.</li>
 *   <li><b>Verify</b>: compare old vs new for every key before trusting the new placement.</li>
 *   <li><b>Cutover</b>: flip reads (and writes) to the new placement. The old data is still there, so
 *       rollback is another flip rather than a restore.</li>
 * </ol>
 * Not modelled: deletes (need tombstones, or a delete during backfill is resurrected by the copy).
 */
public final class ShardMigration {
    public enum Phase { PLANNED, DUAL_WRITING, BACKFILLED, CUT_OVER }

    private final ShardedStore store;
    private final ShardRouter target;
    private Phase phase = Phase.PLANNED;
    private List<String> snapshot = List.of();
    private int cursor = 0;

    public ShardMigration(ShardedStore store, ShardRouter target) {
        this.store = store; this.target = target;
    }

    public Phase phase() { return phase; }

    /** Step 1, and also takes the key snapshot: dual-write is already on, so the snapshot cannot miss later writes. */
    public void startDualWrite() {
        require(Phase.PLANNED);
        store.startDualWrite(target);
        snapshot = store.activeKeys();
        phase = Phase.DUAL_WRITING;
    }

    /** Step 2: copy up to {@code batchSize} keys. Returns how many keys remain. */
    public int backfillStep(int batchSize) {
        require(Phase.DUAL_WRITING);
        ShardRouter old = store.active();
        int end = Math.min(snapshot.size(), cursor + batchSize);
        for (; cursor < end; cursor++) {
            String key = snapshot.get(cursor);
            ShardedStore.Versioned v = store.raw(old.shardFor(key), key);
            if (v != null) store.copyIfNewer(target.shardFor(key), key, v);
        }
        int remaining = snapshot.size() - cursor;
        if (remaining == 0) phase = Phase.BACKFILLED;
        return remaining;
    }

    /** Step 3: keys whose new-placement copy differs from the old one. Must be empty before cutover. */
    public List<String> verify() {
        List<String> bad = new ArrayList<>();
        ShardRouter old = store.active();
        for (String key : store.activeKeys()) {
            var a = store.raw(old.shardFor(key), key);
            var b = store.raw(target.shardFor(key), key);
            if (b == null || a.version() != b.version()) bad.add(key);
        }
        return bad;
    }

    /** Step 4. Refuses to flip unless verification is clean. */
    public void cutover() {
        require(Phase.BACKFILLED);
        List<String> bad = verify();
        if (!bad.isEmpty()) throw new IllegalStateException("verification failed for " + bad.size() + " keys");
        store.cutover();
        phase = Phase.CUT_OVER;
    }

    private void require(Phase expected) {
        if (phase != expected) throw new IllegalStateException("expected phase " + expected + " but was " + phase);
    }
}
