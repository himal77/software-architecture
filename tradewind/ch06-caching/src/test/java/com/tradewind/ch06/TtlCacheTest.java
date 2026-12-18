package com.tradewind.ch06;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class TtlCacheTest {
    private final MutableClock clock = new MutableClock();

    @Test
    void entryLivesUntilTtlThenExpires() {
        var cache = new TtlCache<String, String>(clock, Duration.ofSeconds(10), 0, () -> 0);
        cache.put("BTC", "60000");

        clock.advance(Duration.ofSeconds(9));
        assertThat(cache.get("BTC")).contains("60000");

        clock.advance(Duration.ofSeconds(1)); // exactly at the TTL boundary: expired
        assertThat(cache.get("BTC")).isEmpty();
    }

    @Test
    void expiredEntriesDoNotCountInSize() {
        var cache = new TtlCache<String, String>(clock, Duration.ofSeconds(10), 0, () -> 0);
        cache.put("A", "1");
        cache.put("B", "2");
        clock.advance(Duration.ofSeconds(11));
        assertThat(cache.size()).isZero();
    }

    @Test
    void jitterSpreadsExpiryOfKeysWrittenAtTheSameInstant() {
        var seq = new double[] {0.0, 1.0};
        var i = new AtomicInteger();
        var cache = new TtlCache<String, String>(clock, Duration.ofSeconds(100), 0.2, () -> seq[i.getAndIncrement()]);
        cache.put("EARLY", "x"); // jitter 0   -> expires at 100s
        cache.put("LATE", "y");  // jitter 1.0 -> expires at 120s

        clock.advance(Duration.ofSeconds(100));
        assertThat(cache.get("EARLY")).isEmpty();
        assertThat(cache.get("LATE")).contains("y");

        clock.advance(Duration.ofSeconds(20));
        assertThat(cache.get("LATE")).isEmpty();
    }

    @Test
    void perEntryTtlOverridesDefault() {
        var cache = new TtlCache<String, String>(clock, Duration.ofMinutes(5), 0, () -> 0);
        cache.put("short", "v", Duration.ofSeconds(2));
        clock.advance(Duration.ofSeconds(2));
        assertThat(cache.get("short")).isEmpty();
    }
}
