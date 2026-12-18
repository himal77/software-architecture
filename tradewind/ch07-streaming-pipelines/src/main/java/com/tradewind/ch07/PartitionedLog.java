package com.tradewind.ch07;

import java.util.ArrayList;
import java.util.List;

/**
 * In-memory model of a Kafka topic: N append-only partitions, each an ordered sequence addressed by offset.
 *
 * <p>Why partitions: one log cannot be written or read by more than one machine at a time, so throughput
 * is scaled by splitting the topic. The price is that ORDER IS ONLY GUARANTEED WITHIN A PARTITION. To keep the
 * ordering that matters (all events for one symbol/account in order) we hash the key to pick the partition:
 * same key, same partition, same order. Different keys may interleave arbitrarily, and that is fine.
 *
 * <p>Why the hash uses String.hashCode: its algorithm is specified by the JDK, so the key-to-partition mapping is
 * stable across JVM runs. Note the consequence in real systems: changing the partition count remaps keys and
 * breaks per-key ordering across the change, so partition counts are chosen generously up front.
 */
public final class PartitionedLog<V> {
    private final List<List<LogRecord<V>>> partitions = new ArrayList<>();

    public PartitionedLog(int partitionCount) {
        if (partitionCount <= 0) throw new IllegalArgumentException("need at least one partition");
        for (int i = 0; i < partitionCount; i++) partitions.add(new ArrayList<>());
    }

    public int partitionCount() {
        return partitions.size();
    }

    public int partitionFor(String key) {
        return Math.floorMod(key.hashCode(), partitions.size()); // floorMod: hashCode may be negative
    }

    public synchronized LogRecord<V> append(String key, V value) {
        int p = partitionFor(key);
        List<LogRecord<V>> log = partitions.get(p);
        LogRecord<V> rec = new LogRecord<>(p, log.size(), key, value); // offset = position, so it is gap-free
        log.add(rec);
        return rec;
    }

    /** Reads never remove anything: the log is not a queue. Many groups can read the same data independently. */
    public synchronized List<LogRecord<V>> read(int partition, long fromOffset, int max) {
        List<LogRecord<V>> log = partitions.get(partition);
        int from = (int) Math.min(fromOffset, log.size());
        int to = (int) Math.min((long) from + max, log.size());
        return new ArrayList<>(log.subList(from, to));
    }

    /** The offset the NEXT append will get (also: number of records). */
    public synchronized long endOffset(int partition) {
        return partitions.get(partition).size();
    }
}
