package com.tradewind.ch07;

import java.util.ArrayList;
import java.util.List;

/**
 * Holding area for messages that could not be processed. Each entry keeps the original record and why it
 * failed so an operator can fix the cause and replay it.
 *
 * <p>Why it exists: with a single ordered partition, one poison message that always throws would block
 * every message behind it forever (head-of-line blocking). Parking it in a DLQ keeps the stream moving.
 * The trade-off is that the parked event is processed out of order, or never until someone acts; a DLQ nobody
 * monitors is just a quieter way of losing data, so alert on its depth.
 */
public final class DeadLetterQueue<V> {
    public record DeadLetter<V>(LogRecord<V> record, String reason, int attempts) {}

    private final List<DeadLetter<V>> letters = new ArrayList<>();

    public synchronized void add(LogRecord<V> record, String reason, int attempts) {
        letters.add(new DeadLetter<>(record, reason, attempts));
    }

    public synchronized List<DeadLetter<V>> letters() {
        return List.copyOf(letters);
    }

    public synchronized int size() {
        return letters.size();
    }
}
