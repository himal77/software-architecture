package com.tradewind.ch02;

import com.tradewind.ch02.OutboxStore.OutboxEvent;

/**
 * Polls the outbox and publishes. The order is publish THEN mark-published: a crash in between re-publishes
 * the event on restart (at-least-once). The opposite order would lose events on a crash (at-most-once),
 * which is unacceptable for "fiat deducted". Duplicates are cheap to handle (consumers dedupe on event id);
 * lost events are not recoverable.
 */
public class OutboxRelay {

    @FunctionalInterface
    public interface Publisher {
        void publish(OutboxEvent event);
    }

    private final OutboxStore store;
    private final Publisher publisher;

    public OutboxRelay(OutboxStore store, Publisher publisher) {
        this.store = store;
        this.publisher = publisher;
    }

    /**
     * Publishes pending events in order and stops at the first failure so ordering is preserved
     * (event 2 must never overtake event 1). Returns how many were published and acknowledged.
     */
    public int publishPending() {
        int done = 0;
        for (OutboxEvent e : store.pending()) {
            publisher.publish(e);
            store.markPublished(e.id());
            done++;
        }
        return done;
    }
}
