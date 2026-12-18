package com.tradewind.ch10;

import java.util.HashMap;
import java.util.Map;

/**
 * Loads a wallet from the latest snapshot plus the events after it. A snapshot is only a cache: deleting
 * every snapshot must never change behaviour, only speed, so the event log stays the source of truth.
 */
public final class WalletRepository {
    private final EventStore store;
    private final SnapshotPolicy policy;
    private final Map<String, Wallet> snapshots = new HashMap<>();
    private int lastTailSize;

    public WalletRepository(EventStore store, SnapshotPolicy policy) {
        this.store = store;
        this.policy = policy;
    }

    public Wallet load(String id) {
        var start = snapshots.getOrDefault(id, Wallet.empty(id));
        var tail = store.read(id, start.version());
        lastTailSize = tail.size();
        return Wallet.replay(start, tail);
    }

    public void afterAppend(Wallet before, Wallet after) {
        if (policy.shouldSnapshot(before.version(), after.version())) {
            snapshots.put(after.id(), after);
        }
    }

    public boolean hasSnapshot(String id) { return snapshots.containsKey(id); }

    public int lastTailSize() { return lastTailSize; }

    public void dropSnapshots() { snapshots.clear(); }
}
