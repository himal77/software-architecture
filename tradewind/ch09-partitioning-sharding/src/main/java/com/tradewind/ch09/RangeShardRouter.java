package com.tradewind.ch09;

import java.util.Map;
import java.util.TreeMap;

/**
 * Range partitioning on a numeric/time key: each shard owns [lowerBound, nextLowerBound). Range scans
 * ("all orders from March") hit one or few shards, which hash partitioning cannot do. The price is
 * hot spots: with monotonically increasing IDs or timestamps ALL new writes land on the last range.
 * Use ranges for time-series/archival data; use hashes for point-lookup entities like accounts.
 */
public final class RangeShardRouter implements ShardRouter {
    private final TreeMap<Long, String> lowerBounds = new TreeMap<>();

    public RangeShardRouter(String firstShard) { lowerBounds.put(Long.MIN_VALUE, firstShard); }

    /** Rebalance by splitting: ids >= {@code at} (until the next boundary) move to {@code newShard}. */
    public RangeShardRouter split(long at, String newShard) {
        lowerBounds.put(at, newShard);
        return this;
    }

    public String shardFor(long id) {
        Map.Entry<Long, String> e = lowerBounds.floorEntry(id);
        return e.getValue();
    }

    @Override
    public String shardFor(String key) { return shardFor(Long.parseLong(key)); }
}
