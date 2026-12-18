package com.tradewind.ch06;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class CacheAsideTest {
    private final MutableClock clock = new MutableClock();
    private final AtomicInteger dbCalls = new AtomicInteger();

    private CacheAside<String, String> cacheOver(java.util.function.Function<String, Optional<String>> db) {
        return new CacheAside<>(clock, Duration.ofSeconds(60), Duration.ofSeconds(5), key -> {
            dbCalls.incrementAndGet();
            return db.apply(key);
        });
    }

    @Test
    void secondReadIsServedFromCache() {
        var cache = cacheOver(k -> Optional.of("v-" + k));
        assertThat(cache.get("BTC")).contains("v-BTC");
        assertThat(cache.get("BTC")).contains("v-BTC");
        assertThat(dbCalls).hasValue(1);
    }

    @Test
    void expiredEntryIsReloaded() {
        var cache = cacheOver(k -> Optional.of("v"));
        cache.get("BTC");
        clock.advance(Duration.ofSeconds(61));
        cache.get("BTC");
        assertThat(dbCalls).hasValue(2);
    }

    @Test
    void invalidateForcesReload() {
        var cache = cacheOver(k -> Optional.of("v"));
        cache.get("BTC");
        cache.invalidate("BTC");
        cache.get("BTC");
        assertThat(dbCalls).hasValue(2);
    }

    @Test
    void negativeCachingStopsRepeatedDatabaseHitsForMissingKeys() {
        var cache = cacheOver(k -> Optional.empty());
        for (int i = 0; i < 1_000; i++) assertThat(cache.get("NOPE")).isEmpty();
        assertThat(dbCalls).as("1000 requests for a non-existent key hit the DB once").hasValue(1);
    }

    @Test
    void negativeEntryExpiresQuicklySoANewlyListedSymbolBecomesVisible() {
        var listed = new java.util.concurrent.atomic.AtomicBoolean(false);
        var cache = cacheOver(k -> listed.get() ? Optional.of("now listed") : Optional.empty());
        assertThat(cache.get("NEWCOIN")).isEmpty();

        listed.set(true);
        assertThat(cache.get("NEWCOIN")).as("still negatively cached").isEmpty();

        clock.advance(Duration.ofSeconds(5)); // negative TTL (5s) is much shorter than positive TTL (60s)
        assertThat(cache.get("NEWCOIN")).contains("now listed");
    }

    @Test
    void loaderFailureIsNotCached() {
        var fail = new java.util.concurrent.atomic.AtomicBoolean(true);
        var cache = cacheOver(k -> {
            if (fail.get()) throw new IllegalStateException("db down");
            return Optional.of("ok");
        });
        assertThatThrownBy(() -> cache.get("BTC")).isInstanceOf(IllegalStateException.class);
        fail.set(false);
        assertThat(cache.get("BTC")).contains("ok");
    }

    /** N concurrent misses for one key must cause exactly ONE load. */
    @Test
    void stampedeCausesExactlyOneLoad() throws Exception {
        int threads = 32;
        var loaderStarted = new CountDownLatch(1);
        var releaseLoader = new CountDownLatch(1);
        var allCallersReady = new CountDownLatch(threads);
        var cache = cacheOver(k -> {
            loaderStarted.countDown();
            await(releaseLoader);            // hold the load open so every other caller piles up behind it
            return Optional.of("60000");
        });

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Optional<String>>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    allCallersReady.countDown();
                    return cache.get("BTC");
                }));
            }
            assertThat(loaderStarted.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(allCallersReady.await(5, TimeUnit.SECONDS)).isTrue();
            releaseLoader.countDown();

            for (Future<Optional<String>> f : results) assertThat(f.get(5, TimeUnit.SECONDS)).contains("60000");
        } finally {
            pool.shutdownNow();
        }
        // Holds even if a thread reaches get() only after the load finished: it then hits the cache.
        assertThat(dbCalls).as("stampede protection").hasValue(1);
    }

    @Test
    void differentKeysLoadIndependently() {
        var cache = cacheOver(k -> Optional.of(k));
        cache.get("A");
        cache.get("B");
        assertThat(dbCalls).hasValue(2);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("timed out");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
