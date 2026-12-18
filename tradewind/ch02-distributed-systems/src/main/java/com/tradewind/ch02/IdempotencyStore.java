package com.tradewind.ch02;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Gives a retried POST an "exactly-once EFFECT" on top of at-least-once delivery.
 * The network can only offer at-most-once or at-least-once; the server turns the latter into the former
 * by remembering key -> result.
 *
 * Design choices:
 *  - the payload fingerprint is stored with the key, so a reused key with a different body is rejected
 *    instead of returning an unrelated old result;
 *  - concurrent duplicates (client retries while the first attempt is still running) wait for the first
 *    attempt rather than running a second time, so the store claims the key BEFORE executing;
 *  - a failed attempt releases the key, so the client can retry; caching failures would freeze a transient
 *    error forever;
 *  - entries expire (injected Clock) because a store that grows forever is an outage waiting to happen.
 */
public class IdempotencyStore {

    private record Entry(String fingerprint, Instant createdAt, CompletableFuture<Object> result) { }

    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
    private final Clock clock;
    private final Duration ttl;

    public IdempotencyStore(Clock clock, Duration ttl) {
        this.clock = clock;
        this.ttl = ttl;
    }

    @SuppressWarnings("unchecked")
    public <T> T execute(String key, String payloadFingerprint, Supplier<T> action) {
        Instant now = clock.instant();
        CompletableFuture<Object> mine = new CompletableFuture<>();
        Entry candidate = new Entry(payloadFingerprint, now, mine);

        // Atomic claim: either our entry is installed, or we get the winner's. Expired entries are replaced.
        Entry existing = entries.compute(key, (k, old) ->
                (old == null || isExpired(old, now)) ? candidate : old);

        if (existing != candidate) {
            if (!existing.fingerprint().equals(payloadFingerprint)) {
                throw new ConflictingIdempotencyKeyException(key);
            }
            try {
                return (T) existing.result().join();      // replay, or wait for the in-flight first attempt
            } catch (CompletionException e) {
                // The first attempt failed and released the key: this call becomes a fresh attempt.
                return execute(key, payloadFingerprint, action);
            }
        }

        try {
            T value = action.get();
            mine.complete(value);
            return value;
        } catch (RuntimeException e) {
            entries.remove(key, candidate);               // release so the client may retry
            mine.completeExceptionally(e);
            throw e;
        }
    }

    private boolean isExpired(Entry e, Instant now) {
        return e.createdAt().plus(ttl).isBefore(now);
    }

    public int size() {
        return entries.size();
    }
}
