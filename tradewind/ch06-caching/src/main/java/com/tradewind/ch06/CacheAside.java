package com.tradewind.ch06;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Cache-aside (lazy loading) with two protections that every production cache needs:
 *
 * <ol>
 *   <li><b>Single-flight</b> against a stampede: when a hot key expires and 1,000 requests miss at once, only
 *       ONE of them calls the loader (the database); the other 999 wait for that result. Without this the
 *       database sees 1,000 identical queries exactly when it is least able to cope.</li>
 *   <li><b>Negative caching</b> against penetration: a request for something that does not exist (a mistyped or
 *       malicious symbol) would miss every time and hit the database every time. We cache "not found" for a short
 *       time so repeated bad requests are absorbed by the cache.</li>
 * </ol>
 *
 * <p>The application owns the cache logic (unlike read-through, where the cache itself loads). That keeps
 * the cache a dumb store that can fail or be flushed without taking correctness with it.
 */
public final class CacheAside<K, V> {
    private final TtlCache<K, Optional<V>> cache; // Optional.empty() is the negative-cache marker
    private final Function<K, Optional<V>> loader;
    private final Duration positiveTtl;
    private final Duration negativeTtl;
    private final ConcurrentHashMap<K, CompletableFuture<Optional<V>>> inFlight = new ConcurrentHashMap<>();

    public CacheAside(Clock clock, Duration positiveTtl, Duration negativeTtl,
                      Function<K, Optional<V>> loader) {
        // No jitter here on purpose: jitter belongs to the TTL policy and is tested on TtlCache itself.
        this.cache = new TtlCache<>(clock, positiveTtl, 0.0, () -> 0.0);
        this.loader = loader;
        this.positiveTtl = positiveTtl;
        this.negativeTtl = negativeTtl;
    }

    public Optional<V> get(K key) {
        Optional<Optional<V>> cached = cache.get(key);
        if (cached.isPresent()) return cached.get();

        CompletableFuture<Optional<V>> mine = new CompletableFuture<>();
        CompletableFuture<Optional<V>> leader = inFlight.putIfAbsent(key, mine);
        if (leader != null) return leader.join(); // follower: wait for the single load already running

        try {
            // Double-check: another leader may have finished between our first read and our registration.
            cached = cache.get(key);
            Optional<V> result;
            if (cached.isPresent()) {
                result = cached.get();
            } else {
                result = loader.apply(key);
                // Populate BEFORE removing the in-flight marker, otherwise a latecomer finds neither and reloads.
                cache.put(key, result, result.isPresent() ? positiveTtl : negativeTtl);
            }
            mine.complete(result);
            return result;
        } catch (RuntimeException e) {
            mine.completeExceptionally(e); // failures are shared with waiters but never cached
            throw e;
        } finally {
            inFlight.remove(key, mine);
        }
    }

    /** Call after you change the source of truth. Delete, do not update: deleting cannot race into stale data. */
    public void invalidate(K key) {
        cache.remove(key);
    }
}
