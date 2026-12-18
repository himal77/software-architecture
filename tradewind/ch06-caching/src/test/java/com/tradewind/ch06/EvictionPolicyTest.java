package com.tradewind.ch06;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class EvictionPolicyTest {

    @Test
    void lruEvictsLeastRecentlyUsed() {
        var cache = new LruCache<String, Integer>(2);
        cache.put("BTC", 1);
        cache.put("ETH", 2);
        cache.put("SOL", 3); // BTC is oldest and untouched -> evicted

        assertThat(cache.get("BTC")).isEmpty();
        assertThat(cache.get("ETH")).contains(2);
        assertThat(cache.get("SOL")).contains(3);
    }

    @Test
    void lruReadRefreshesRecency() {
        var cache = new LruCache<String, Integer>(2);
        cache.put("BTC", 1);
        cache.put("ETH", 2);
        cache.get("BTC");    // BTC is now most recent, ETH is the eviction candidate
        cache.put("SOL", 3);

        assertThat(cache.get("ETH")).isEmpty();
        assertThat(cache.get("BTC")).contains(1);
    }

    @Test
    void lruTracksHitsMissesAndRatio() {
        var cache = new LruCache<String, Integer>(2);
        cache.put("BTC", 1);
        cache.get("BTC");
        cache.get("BTC");
        cache.get("XRP");

        assertThat(cache.hits()).isEqualTo(2);
        assertThat(cache.misses()).isEqualTo(1);
        assertThat(cache.hitRatio()).isCloseTo(2.0 / 3.0, org.assertj.core.data.Offset.offset(1e-9));
    }

    @Test
    void lruNeverExceedsCapacity() {
        var cache = new LruCache<Integer, Integer>(100);
        for (int i = 0; i < 10_000; i++) cache.put(i, i);
        assertThat(cache.size()).isEqualTo(100);
    }

    @Test
    void lfuKeepsFrequentlyUsedEvenWhenOlder() {
        var cache = new LfuCache<String, Integer>(2);
        cache.put("BTC", 1);
        cache.get("BTC");
        cache.get("BTC");    // BTC freq 3
        cache.put("ETH", 2); // freq 1
        cache.put("SOL", 3); // evicts ETH (lowest frequency), although BTC is older

        assertThat(cache.get("ETH")).isEmpty();
        assertThat(cache.get("BTC")).contains(1);
    }

    @Test
    void lfuScanDoesNotFlushHotKeyButLruDoes() {
        // The classic argument for LFU: a one-off scan of cold keys.
        var lru = new LruCache<String, Integer>(2);
        var lfu = new LfuCache<String, Integer>(2);
        for (Cache<String, Integer> c : java.util.List.of(lru, lfu)) {
            c.put("HOT", 1);
            for (int i = 0; i < 5; i++) c.get("HOT");
            c.put("cold1", 1);
            c.put("cold2", 1); // scan pushes through
        }
        assertThat(lru.get("HOT")).isEmpty();
        assertThat(lfu.get("HOT")).contains(1);
    }

    @Test
    void lfuBreaksTiesByLeastRecent() {
        var cache = new LfuCache<String, Integer>(2);
        cache.put("A", 1);
        cache.put("B", 2); // both freq 1, A older
        cache.put("C", 3);

        assertThat(cache.get("A")).isEmpty();
        assertThat(cache.get("B")).contains(2);
    }

    @Test
    void rejectsInvalidCapacityAndNullValues() {
        assertThatThrownBy(() -> new LruCache<String, String>(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LfuCache<String, String>(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LruCache<String, String>(1).put("k", null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
