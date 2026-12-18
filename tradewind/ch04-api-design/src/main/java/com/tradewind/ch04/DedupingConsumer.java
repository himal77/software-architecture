package com.tradewind.ch04;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Idempotent consumer: at-least-once delivery + dedup on the CloudEvent id = effectively-once
 * processing. In production the "seen" set is a table with a unique constraint, written in the same
 * transaction as the side effect.
 */
public class DedupingConsumer implements Consumer<CloudEvent> {

    private final Set<String> seen = ConcurrentHashMap.newKeySet();
    private final Consumer<CloudEvent> delegate;

    public DedupingConsumer(Consumer<CloudEvent> delegate) {
        this.delegate = delegate;
    }

    @Override
    public void accept(CloudEvent event) {
        if (seen.add(event.dedupKey())) delegate.accept(event);
    }
}
