package com.tradewind.ch06;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Capacity-bounded cache that evicts the Least Recently Used entry.
 *
 * <p>Why LRU: market data has strong temporal locality (the symbols people looked at a second ago are the
 * ones they look at next), so "recently used" is a cheap, good predictor of "will be used again".
 *
 * <p>Why LinkedHashMap: access-ordered mode is a hash map plus a doubly linked list, giving O(1) get and put.
 * Writing our own list would add bugs and no value. Methods are synchronized because even a read mutates the
 * recency order, so a read-write lock would not help.
 */
public final class LruCache<K, V> implements Cache<K, V> {
    private final int capacity;
    private final LinkedHashMap<K, V> map;
    private long hits;
    private long misses;

    public LruCache(int capacity) {
        if (capacity <= 0) throw new IllegalArgumentException("capacity must be positive");
        this.capacity = capacity;
        this.map = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
                return size() > LruCache.this.capacity;
            }
        };
    }

    @Override
    public synchronized Optional<V> get(K key) {
        V v = map.get(key); // access-ordered: this moves the key to "most recent"
        if (v == null) {
            misses++;
            return Optional.empty();
        }
        hits++;
        return Optional.of(v);
    }

    @Override
    public synchronized void put(K key, V value) {
        if (value == null) throw new IllegalArgumentException("null values are not cacheable; use negative caching");
        map.put(key, value);
    }

    @Override
    public synchronized void remove(K key) {
        map.remove(key);
    }

    @Override
    public synchronized int size() {
        return map.size();
    }

    public synchronized long hits() {
        return hits;
    }

    public synchronized long misses() {
        return misses;
    }

    /** The number you watch on a dashboard: persistently low means the cache is mis-sized or mis-keyed. */
    public synchronized double hitRatio() {
        long total = hits + misses;
        return total == 0 ? 0.0 : (double) hits / total;
    }
}
