package com.tradewind.ch06;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.Function;

/**
 * The market-data quote cache with stale-while-revalidate.
 *
 * <p>A quote has three ages:
 * <ul>
 *   <li>fresh (younger than {@code freshFor}): serve from cache, do nothing;</li>
 *   <li>stale (older than that but within {@code staleFor} more): serve the old quote IMMEDIATELY and refresh in
 *       the background, so no user waits on the upstream feed just because a TTL elapsed;</li>
 *   <li>too old: the value is not safe to show, so the caller waits for a synchronous load.</li>
 * </ul>
 * For a price display, a 2-second-old price is acceptable and a 2-second spinner is not. That asymmetry is
 * the whole argument for stale-while-revalidate. Trading decisions still use the authoritative price at
 * execution time; this cache is for display only.
 *
 * <p>If the background refresh fails we keep serving the stale quote (stale-if-error) until it becomes too old.
 */
public final class QuoteService {
    private record Entry(Quote quote, Instant fetchedAt) {}

    private final Clock clock;
    private final Duration freshFor;
    private final Duration staleFor;
    private final Function<String, Optional<Quote>> upstream;
    private final Executor refresher;
    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
    // One refresh per symbol at a time, otherwise stale hits would themselves create a stampede upstream.
    private final ConcurrentHashMap<String, Boolean> refreshing = new ConcurrentHashMap<>();

    public QuoteService(Clock clock, Duration freshFor, Duration staleFor,
                        Function<String, Optional<Quote>> upstream, Executor refresher) {
        this.clock = clock;
        this.freshFor = freshFor;
        this.staleFor = staleFor;
        this.upstream = upstream;
        this.refresher = refresher;
    }

    public Optional<Quote> quote(String symbol) {
        Entry e = entries.get(symbol);
        if (e != null) {
            Duration age = Duration.between(e.fetchedAt(), clock.instant());
            if (age.compareTo(freshFor) < 0) return Optional.of(e.quote());
            if (age.compareTo(freshFor.plus(staleFor)) < 0) {
                refreshInBackground(symbol);
                return Optional.of(e.quote());
            }
        }
        return loadNow(symbol);
    }

    private Optional<Quote> loadNow(String symbol) {
        Optional<Quote> q = upstream.apply(symbol);
        q.ifPresent(v -> entries.put(symbol, new Entry(v, clock.instant())));
        return q;
    }

    private void refreshInBackground(String symbol) {
        if (refreshing.putIfAbsent(symbol, Boolean.TRUE) != null) return;
        try {
            refresher.execute(() -> {
                try {
                    loadNow(symbol);
                } catch (RuntimeException ignored) {
                    // keep the stale entry; it will age out on its own
                } finally {
                    refreshing.remove(symbol);
                }
            });
        } catch (RuntimeException rejected) {
            refreshing.remove(symbol); // executor saturated: serve stale, try again on the next read
        }
    }
}
