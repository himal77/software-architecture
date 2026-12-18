package com.tradewind.ch07;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * A queue with a hard capacity: the simplest honest form of back-pressure.
 *
 * <p>An unbounded queue between a fast producer and a slow consumer does not remove the problem, it hides it
 * until the JVM runs out of memory. A bounded queue forces the choice into the open:
 * <ul>
 *   <li>{@link #put} blocks the producer, slowing it to the consumer's pace (use when the producer can wait);</li>
 *   <li>{@link #offer(Object)} rejects immediately so the caller can shed load or return HTTP 429
 *       (use when waiting would pile up threads, e.g. a public API).</li>
 * </ul>
 */
public final class BoundedQueue<T> {
    private final BlockingQueue<T> queue;
    private long rejected;

    public BoundedQueue(int capacity) {
        this.queue = new ArrayBlockingQueue<>(capacity);
    }

    /** Non-blocking: false means "full, you decide what to do". */
    public boolean offer(T item) {
        boolean ok = queue.offer(item);
        if (!ok) synchronized (this) { rejected++; }
        return ok;
    }

    /** Waits up to {@code wait} for space, then gives up. */
    public boolean offer(T item, Duration wait) throws InterruptedException {
        boolean ok = queue.offer(item, wait.toNanos(), TimeUnit.NANOSECONDS);
        if (!ok) synchronized (this) { rejected++; }
        return ok;
    }

    /** Blocks until there is room. The producer is slowed down: that IS the back-pressure. */
    public void put(T item) throws InterruptedException {
        queue.put(item);
    }

    public Optional<T> poll() {
        return Optional.ofNullable(queue.poll());
    }

    public T take() throws InterruptedException {
        return queue.take();
    }

    public int size() {
        return queue.size();
    }

    public synchronized long rejectedCount() {
        return rejected;
    }
}
