package com.tradewind.ch09;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * In-memory sharded key/value store (shards = named maps). Every value carries a version from one
 * monotonic counter so that "which copy is newer" is decidable; a migration's backfill needs that
 * to avoid overwriting a fresh dual-written value with a stale copied one.
 */
public final class ShardedStore {
    public record Versioned(long value, long version) {}

    private final Map<String, Map<String, Versioned>> shards = new TreeMap<>();
    private ShardRouter active;
    private ShardRouter pending; // non-null while dual-writing
    private long clock = 0;

    public ShardedStore(ShardRouter active) { this.active = active; }

    public void put(String key, long value) {
        Versioned v = new Versioned(value, ++clock);
        shards.computeIfAbsent(active.shardFor(key), s -> new TreeMap<>()).put(key, v);
        if (pending != null) { // dual write: the new placement stays current while we migrate
            shards.computeIfAbsent(pending.shardFor(key), s -> new TreeMap<>()).put(key, v);
        }
    }

    public Long get(String key) {
        Versioned v = raw(active.shardFor(key), key);
        return v == null ? null : v.value();
    }

    Versioned raw(String shard, String key) {
        Map<String, Versioned> m = shards.get(shard);
        return m == null ? null : m.get(key);
    }

    /** Copy only if the destination has nothing or something older. Idempotent, so retries are safe. */
    void copyIfNewer(String shard, String key, Versioned v) {
        Map<String, Versioned> m = shards.computeIfAbsent(shard, s -> new TreeMap<>());
        Versioned existing = m.get(key);
        if (existing == null || existing.version() < v.version()) m.put(key, v);
    }

    /** Every key currently owned by the ACTIVE placement, as a stable snapshot. */
    List<String> activeKeys() {
        List<String> keys = new ArrayList<>();
        for (var shard : shards.entrySet()) {
            for (String k : shard.getValue().keySet()) {
                if (shard.getKey().equals(active.shardFor(k))) keys.add(k);
            }
        }
        keys.sort(String::compareTo);
        return keys;
    }

    void startDualWrite(ShardRouter target) { this.pending = target; }
    ShardRouter pending() { return pending; }
    ShardRouter active() { return active; }

    void cutover() { this.active = pending; this.pending = null; }

    public int size(String shard) { return shards.getOrDefault(shard, Map.of()).size(); }
}
