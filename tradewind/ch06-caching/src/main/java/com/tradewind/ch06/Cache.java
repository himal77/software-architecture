package com.tradewind.ch06;

import java.util.Optional;

/**
 * The smallest contract every cache in this chapter honours. Keeping it tiny lets callers swap eviction
 * policies (LRU, LFU, TTL) without changing code, which is exactly what you want when production traffic
 * proves your first policy wrong.
 */
public interface Cache<K, V> {
    Optional<V> get(K key);

    void put(K key, V value);

    void remove(K key);

    int size();
}
