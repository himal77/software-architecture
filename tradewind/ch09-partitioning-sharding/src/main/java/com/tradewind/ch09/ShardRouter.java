package com.tradewind.ch09;

/** Maps a partition key (e.g. accountId) to the name of the shard that owns it. */
public interface ShardRouter {
    String shardFor(String key);
}
