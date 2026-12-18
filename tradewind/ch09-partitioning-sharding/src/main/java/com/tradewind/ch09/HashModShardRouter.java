package com.tradewind.ch09;

/**
 * {@code hash(key) mod N}. Perfectly even and trivially simple, but N is baked into every key's
 * placement: going from 10 to 11 shards changes the answer for ~91% of keys (only keys whose
 * hash agrees mod 10 and mod 11 stay). That means a near-total data reshuffle to add one node.
 * Fine for a fixed-size cluster; wrong for one that must grow.
 */
public final class HashModShardRouter implements ShardRouter {
    private final int shards;

    public HashModShardRouter(int shards) {
        if (shards < 1) throw new IllegalArgumentException("need at least one shard");
        this.shards = shards;
    }

    @Override
    public String shardFor(String key) {
        // floorMod: the hash is a signed long and a plain % could yield a negative index
        return "shard-" + Math.floorMod(Hashing.hash64(key), (long) shards);
    }
}
