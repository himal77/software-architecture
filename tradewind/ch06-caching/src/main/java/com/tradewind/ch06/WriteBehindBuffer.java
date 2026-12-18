package com.tradewind.ch06;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Write-behind (write-back): writes are acknowledged once they are in memory and persisted later in batches.
 *
 * <p>Why: a database handles one batch insert of 500 rows far more cheaply than 500 single inserts, and the
 * caller no longer waits for the disk. Good for high-volume, loss-tolerant data (view counters, last-seen
 * prices, analytics); wrong for money.
 *
 * <p>THE TRADE-OFF, stated plainly: anything in the buffer when the process dies is lost. The loss is bounded
 * by {@code maxBatchSize} entries or {@code maxDelay} of writes, never more. {@link #crash()} models this so the
 * test suite documents it instead of hoping nobody notices.
 *
 * <p>Writes to the same key coalesce (latest wins): a symbol updated 200 times per second needs one row write,
 * not 200. Flushing is driven by put() and tick() rather than a hidden thread so behaviour is deterministic;
 * production code calls tick() from a scheduler.
 */
public final class WriteBehindBuffer<K, V> {
    private final Clock clock;
    private final int maxBatchSize;
    private final Duration maxDelay;
    private final Consumer<Map<K, V>> sink; // the "database": receives a whole batch
    private final Map<K, V> pending = new LinkedHashMap<>();
    private Instant oldestPendingAt;
    private int flushCount;

    public WriteBehindBuffer(Clock clock, int maxBatchSize, Duration maxDelay, Consumer<Map<K, V>> sink) {
        if (maxBatchSize <= 0) throw new IllegalArgumentException("maxBatchSize must be positive");
        this.clock = clock;
        this.maxBatchSize = maxBatchSize;
        this.maxDelay = maxDelay;
        this.sink = sink;
    }

    public synchronized void put(K key, V value) {
        if (pending.isEmpty()) oldestPendingAt = clock.instant();
        pending.put(key, value);
        if (pending.size() >= maxBatchSize) flush();
        else tick();
    }

    /** Flush if the oldest pending write has waited too long. Bounds the loss window in TIME, not just size. */
    public synchronized void tick() {
        if (!pending.isEmpty() && !clock.instant().isBefore(oldestPendingAt.plus(maxDelay))) flush();
    }

    public synchronized void flush() {
        if (pending.isEmpty()) return;
        sink.accept(new LinkedHashMap<>(pending));
        // Clear only after the sink succeeded: if it throws, the data stays buffered and is retried next time.
        pending.clear();
        flushCount++;
    }

    /** Read-your-writes: a reader must see a value that was acknowledged but is not in the database yet. */
    public synchronized Optional<V> peek(K key) {
        return Optional.ofNullable(pending.get(key));
    }

    public synchronized int pendingCount() {
        return pending.size();
    }

    public synchronized int flushCount() {
        return flushCount;
    }

    /** Simulates kill -9: whatever was only in memory is gone. Returns the keys of the lost, acknowledged writes. */
    public synchronized List<K> crash() {
        List<K> lost = new ArrayList<>(pending.keySet());
        pending.clear();
        return lost;
    }
}
