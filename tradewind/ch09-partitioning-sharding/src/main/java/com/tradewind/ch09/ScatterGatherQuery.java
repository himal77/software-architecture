package com.tradewind.ch09;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Cross-shard query without a shared index: ask every shard (scatter), merge the answers (gather).
 * For "top N" each shard returns only ITS top N, because the global top N can only contain items that
 * are in some shard's local top N. That is correct only when each key lives on exactly one shard;
 * during a migration (key on two shards) the merge must de-duplicate. Latency is that of the slowest
 * shard, so scatter-gather is for occasional/analytical queries, not the hot path.
 */
public final class ScatterGatherQuery {
    private ScatterGatherQuery() {}

    public record Entry(String key, long value) {}

    /** What a shard can answer. */
    public interface ShardView {
        List<Entry> topN(int n);
    }

    /** Value descending, key ascending: a total order so ties cannot make results non-deterministic. */
    public static final Comparator<Entry> ORDER =
            Comparator.comparingLong(Entry::value).reversed().thenComparing(Entry::key);

    public static List<Entry> topN(List<? extends ShardView> shards, int n) {
        List<Entry> gathered = new ArrayList<>();
        for (ShardView s : shards) gathered.addAll(s.topN(n)); // in reality: issued in parallel
        gathered.sort(ORDER);
        return gathered.subList(0, Math.min(n, gathered.size()));
    }
}
