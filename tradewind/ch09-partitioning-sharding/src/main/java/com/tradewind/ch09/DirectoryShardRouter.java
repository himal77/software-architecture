package com.tradewind.ch09;

import java.util.HashMap;
import java.util.Map;

/**
 * Directory (lookup) partitioning: an explicit key -> shard table, with a fallback router for keys
 * that have no entry. Gives total freedom (move ONE whale tenant to its own shard without touching
 * anyone else) at the cost of the directory being a critical, cached, highly available component
 * on every request path. Production designs keep the directory small by storing only the exceptions.
 */
public final class DirectoryShardRouter implements ShardRouter {
    private final Map<String, String> overrides = new HashMap<>();
    private final ShardRouter fallback;

    public DirectoryShardRouter(ShardRouter fallback) { this.fallback = fallback; }

    /** Pin a key to a shard. The caller is responsible for moving the data first (see ShardMigration). */
    public void move(String key, String shard) { overrides.put(key, shard); }

    public int overrideCount() { return overrides.size(); }

    @Override
    public String shardFor(String key) {
        String s = overrides.get(key);
        return s != null ? s : fallback.shardFor(key);
    }
}
