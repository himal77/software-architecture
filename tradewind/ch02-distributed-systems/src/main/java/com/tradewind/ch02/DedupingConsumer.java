package com.tradewind.ch02;

import com.tradewind.ch02.OutboxStore.OutboxEvent;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * At-least-once delivery + an idempotent consumer = exactly-once effect. The consumer remembers event ids;
 * in production that set lives in the same transaction as the consumer's own side effect.
 */
public class DedupingConsumer {
    private final Set<String> seen = new HashSet<>();
    private final List<OutboxEvent> processed = new ArrayList<>();

    public void accept(OutboxEvent e) {
        if (seen.add(e.id())) {
            processed.add(e);
        }
    }

    public List<OutboxEvent> processed() {
        return List.copyOf(processed);
    }
}
