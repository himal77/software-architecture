package com.tradewind.ch07;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Consumer group: a set of members that share a topic's partitions so that each partition is read by
 * exactly one member at a time.
 *
 * <p>Key rules modelled here, each of which has a test:
 * <ul>
 *   <li><b>One owner per partition.</b> This gives per-partition ordering to the consumer and means members never
 *       duplicate each other's work. Parallelism is therefore capped by the partition count.</li>
 *   <li><b>Committed offsets live with the group, not the member.</b> A new owner resumes from the last commit.</li>
 *   <li><b>Commit after processing = at-least-once.</b> If a member dies after processing but before committing,
 *       its successor re-reads from the old commit and the records are delivered AGAIN. We choose duplicates over
 *       loss and make the consumer idempotent (see {@link IdempotentConsumer}).</li>
 *   <li><b>Rebalance</b> on join/leave: assignments are recomputed and everyone's read position is reset to the last
 *       commit (uncommitted progress is deliberately forgotten).</li>
 * </ul>
 */
public final class ConsumerGroup<V> {
    private final PartitionedLog<V> log;
    private final TreeSet<String> members = new TreeSet<>(); // sorted => deterministic assignment
    private final Map<String, List<Integer>> assignment = new HashMap<>();
    private final Map<Integer, Long> committed = new HashMap<>();
    private final Map<Integer, Long> position = new HashMap<>(); // next offset to hand out (in-flight, uncommitted)
    private int rebalances;

    public ConsumerGroup(PartitionedLog<V> log) {
        this.log = log;
    }

    public synchronized void join(String member) {
        members.add(member);
        rebalance();
    }

    /** Graceful leave: the member should have committed first. Same effect as a crash on the assignment side. */
    public synchronized void leave(String member) {
        if (members.remove(member)) rebalance();
    }

    /**
     * Crash: the member vanishes WITHOUT committing. Identical to leave() on purpose, because the group cannot tell
     * the difference; only the commit history differs, and that is what decides what gets redelivered.
     */
    public synchronized void crash(String member) {
        leave(member);
    }

    public synchronized List<Integer> assignmentOf(String member) {
        return List.copyOf(assignment.getOrDefault(member, List.of()));
    }

    public synchronized int rebalanceCount() {
        return rebalances;
    }

    /** Fetch up to {@code max} records per owned partition, advancing the in-flight position but NOT the commit. */
    public synchronized List<LogRecord<V>> poll(String member, int max) {
        List<LogRecord<V>> out = new ArrayList<>();
        for (int p : assignmentOf(member)) {
            long from = position.getOrDefault(p, committed.getOrDefault(p, 0L));
            List<LogRecord<V>> batch = log.read(p, from, max);
            position.put(p, from + batch.size());
            out.addAll(batch);
        }
        return out;
    }

    /** Commit everything this member has polled so far: the "I have finished processing these" signal. */
    public synchronized void commit(String member) {
        for (int p : assignmentOf(member)) {
            committed.put(p, position.getOrDefault(p, committed.getOrDefault(p, 0L)));
        }
    }

    public synchronized long committedOffset(int partition) {
        return committed.getOrDefault(partition, 0L);
    }

    /** How far behind the group is: the first number to alert on in a streaming system. */
    public synchronized long lag() {
        long total = 0;
        for (int p = 0; p < log.partitionCount(); p++) total += log.endOffset(p) - committedOffset(p);
        return total;
    }

    private void rebalance() {
        rebalances++;
        assignment.clear();
        position.clear(); // new owners start from the last COMMIT, never from someone else's in-flight position
        List<String> sorted = new ArrayList<>(members);
        for (String m : sorted) assignment.put(m, new ArrayList<>());
        if (sorted.isEmpty()) return;
        for (int p = 0; p < log.partitionCount(); p++) {
            assignment.get(sorted.get(p % sorted.size())).add(p); // round-robin: each partition has exactly one owner
        }
    }
}
