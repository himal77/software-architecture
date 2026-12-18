package com.tradewind.ch02;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The outbox table. In production this is a table in the SAME database as the business data, so one local
 * transaction covers both writes; we cannot put Kafka inside a DB transaction, but we can put a row in it.
 * Rows stay "unpublished" until a relay has handed them to the broker, which is what makes a relay crash harmless.
 */
public class OutboxStore {

    public record OutboxEvent(String id, String type, String payload) { }

    private final Map<String, OutboxEvent> unpublished = new LinkedHashMap<>();  // insertion order = publish order
    private final List<OutboxEvent> all = new ArrayList<>();

    public synchronized OutboxEvent append(String id, String type, String payload) {
        OutboxEvent e = new OutboxEvent(id, type, payload);
        unpublished.put(id, e);
        all.add(e);
        return e;
    }

    public synchronized List<OutboxEvent> pending() {
        return List.copyOf(unpublished.values());
    }

    public synchronized void markPublished(String eventId) {
        unpublished.remove(eventId);
    }

    public synchronized int totalEvents() {
        return all.size();
    }
}
