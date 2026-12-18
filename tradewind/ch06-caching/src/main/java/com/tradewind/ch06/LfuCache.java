package com.tradewind.ch06;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Capacity-bounded cache that evicts the Least Frequently Used entry (ties broken by least recent).
 *
 * <p>Why it exists next to LRU: LRU is fooled by a one-off scan (one pass over 10,000 rarely-viewed symbols
 * flushes the genuinely hot ones). LFU keeps what is popular over time. The price is that old popularity never
 * decays here, so a once-hot symbol can squat in the cache; real implementations (e.g. TinyLFU) age counters.
 *
 * <p>Complexity: frequency buckets in a TreeMap give O(log F) where F is the number of distinct frequencies,
 * which is tiny in practice. A fully O(1) LFU exists but is much harder to read.
 */
public final class LfuCache<K, V> implements Cache<K, V> {
    private final int capacity;
    private final Map<K, V> values = new HashMap<>();
    private final Map<K, Integer> freq = new HashMap<>();
    private final TreeMap<Integer, LinkedHashSet<K>> buckets = new TreeMap<>();

    public LfuCache(int capacity) {
        if (capacity <= 0) throw new IllegalArgumentException("capacity must be positive");
        this.capacity = capacity;
    }

    @Override
    public synchronized Optional<V> get(K key) {
        V v = values.get(key);
        if (v == null) return Optional.empty();
        touch(key);
        return Optional.of(v);
    }

    @Override
    public synchronized void put(K key, V value) {
        if (value == null) throw new IllegalArgumentException("null values are not cacheable");
        if (values.containsKey(key)) {
            values.put(key, value);
            touch(key);
            return;
        }
        if (values.size() >= capacity) evictOne();
        values.put(key, value);
        freq.put(key, 1);
        buckets.computeIfAbsent(1, f -> new LinkedHashSet<>()).add(key);
    }

    @Override
    public synchronized void remove(K key) {
        if (values.remove(key) == null) return;
        int f = freq.remove(key);
        removeFromBucket(key, f);
    }

    @Override
    public synchronized int size() {
        return values.size();
    }

    private void touch(K key) {
        int f = freq.get(key);
        removeFromBucket(key, f);
        freq.put(key, f + 1);
        buckets.computeIfAbsent(f + 1, x -> new LinkedHashSet<>()).add(key);
    }

    private void evictOne() {
        // insertion order inside a bucket = least recently touched first
        K victim = buckets.firstEntry().getValue().iterator().next();
        remove(victim);
    }

    private void removeFromBucket(K key, int f) {
        var set = buckets.get(f);
        set.remove(key);
        if (set.isEmpty()) buckets.remove(f);
    }
}
