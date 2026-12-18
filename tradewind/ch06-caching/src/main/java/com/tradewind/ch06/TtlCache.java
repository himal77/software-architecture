package com.tradewind.ch06;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.DoubleSupplier;

/**
 * Cache whose entries expire after a time-to-live. TTL is the cheap, always-correct-eventually answer to
 * invalidation: even if you forget to invalidate, staleness is bounded by the TTL.
 *
 * <p>Two design choices worth defending:
 * <ul>
 *   <li><b>Injected Clock</b>: tests move time by hand, so expiry is deterministic and no test sleeps.</li>
 *   <li><b>Jitter</b>: if 5,000 quotes are loaded in the same second with an identical TTL they all expire in
 *       the same second and the database takes 5,000 simultaneous reloads (a synchronized expiry stampede).
 *       Adding a random extra of up to {@code jitterFraction * ttl} spreads the expiries out.</li>
 * </ul>
 * Expiry is lazy (checked on read) to keep the class free of background threads; a real cache also sweeps.
 */
public final class TtlCache<K, V> implements Cache<K, V> {
    private record Entry<V>(V value, Instant expiresAt) {}

    private final Clock clock;
    private final Duration defaultTtl;
    private final double jitterFraction;
    private final DoubleSupplier random; // returns [0,1); injected so tests control "randomness"
    private final Map<K, Entry<V>> map = new HashMap<>();

    public TtlCache(Clock clock, Duration defaultTtl, double jitterFraction, DoubleSupplier random) {
        if (defaultTtl.isZero() || defaultTtl.isNegative()) throw new IllegalArgumentException("ttl must be positive");
        if (jitterFraction < 0 || jitterFraction > 1) throw new IllegalArgumentException("jitter must be in [0,1]");
        this.clock = clock;
        this.defaultTtl = defaultTtl;
        this.jitterFraction = jitterFraction;
        this.random = random;
    }

    @Override
    public synchronized Optional<V> get(K key) {
        Entry<V> e = map.get(key);
        if (e == null) return Optional.empty();
        if (!clock.instant().isBefore(e.expiresAt())) { // expired: evict on read
            map.remove(key);
            return Optional.empty();
        }
        return Optional.of(e.value());
    }

    @Override
    public void put(K key, V value) {
        put(key, value, defaultTtl);
    }

    /** Per-entry TTL, used for negative caching where "not found" should live far shorter than real data. */
    public synchronized void put(K key, V value, Duration ttl) {
        if (value == null) throw new IllegalArgumentException("null values are not cacheable");
        long extraMillis = (long) (ttl.toMillis() * jitterFraction * random.getAsDouble());
        map.put(key, new Entry<>(value, clock.instant().plus(ttl).plusMillis(extraMillis)));
    }

    @Override
    public synchronized void remove(K key) {
        map.remove(key);
    }

    /** Counts only live entries, so the number matches what get() would return. */
    @Override
    public synchronized int size() {
        Instant now = clock.instant();
        map.values().removeIf(e -> !now.isBefore(e.expiresAt()));
        return map.size();
    }
}
