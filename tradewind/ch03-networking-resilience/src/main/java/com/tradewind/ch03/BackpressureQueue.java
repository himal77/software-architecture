package com.tradewind.ch03;

import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

/**
 * A BOUNDED hand-off between a fast producer and a slow consumer. Boundedness is the back-pressure: when the queue
 * is full, {@code offer} says no and the producer must slow down, drop, or push the signal upstream (Kafka: stop
 * polling; gRPC: HTTP/2 window shrinks). An unbounded queue hides the mismatch until the JVM runs out of memory,
 * and in the meantime every queued item gets staler.
 */
public class BackpressureQueue<T> {
    private final BlockingQueue<T> queue;
    private long rejected;

    public BackpressureQueue(int capacity) {
        this.queue = new ArrayBlockingQueue<>(capacity);
    }

    /** @return false when full: the caller must react (slow down / shed), never silently ignore. */
    public synchronized boolean offer(T item) {
        boolean accepted = queue.offer(item);
        if (!accepted) rejected++;
        return accepted;
    }

    public Optional<T> poll() {
        return Optional.ofNullable(queue.poll());
    }

    public int size() {
        return queue.size();
    }

    public synchronized long rejectedCount() {
        return rejected;
    }
}
