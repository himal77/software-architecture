package com.tradewind.ch09;

import java.util.List;
import java.util.function.IntSupplier;
import java.util.function.ToLongFunction;
import java.util.stream.IntStream;

/**
 * Hot-key splitting ("salting"): one logical key becomes k physical keys {@code key#0..key#k-1}, so its
 * writes spread over up to k shards instead of hammering one. The cost moves to reads, which must
 * fan in over all k sub-keys. It therefore suits write-heavy, aggregate-on-read data (counters,
 * order-book depth, a platform-wide fee wallet), not data that needs a single-row transaction.
 * The suffix source is injected so tests are deterministic.
 */
public final class KeySplitter {
    private final int splits;
    private final IntSupplier suffixSource; // returns [0, splits)

    public KeySplitter(int splits, IntSupplier suffixSource) {
        if (splits < 1) throw new IllegalArgumentException("splits must be >= 1");
        this.splits = splits;
        this.suffixSource = suffixSource;
    }

    /** Physical key for one write. */
    public String writeKey(String logicalKey) {
        int s = suffixSource.getAsInt();
        if (s < 0 || s >= splits) throw new IllegalStateException("suffix out of range: " + s);
        return logicalKey + "#" + s;
    }

    /** Every physical key a reader must visit. */
    public List<String> readKeys(String logicalKey) {
        return IntStream.range(0, splits).mapToObj(i -> logicalKey + "#" + i).toList();
    }

    /** Fan-in read for additive data. */
    public long sum(String logicalKey, ToLongFunction<String> readPhysical) {
        return readKeys(logicalKey).stream().mapToLong(readPhysical).sum();
    }
}
