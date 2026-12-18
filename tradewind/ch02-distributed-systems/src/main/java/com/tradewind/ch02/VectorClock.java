package com.tradewind.ch02;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Immutable vector clock. Immutability matters: versions of a value (a cart, an order amendment) are stored
 * side by side, and a clock that mutates under a stored version corrupts the history.
 * Unlike Lamport it can say CONCURRENT, i.e. "neither saw the other": a real conflict to resolve,
 * where last-write-wins would silently destroy one of the writes.
 */
public final class VectorClock {

    public enum Ordering { BEFORE, AFTER, EQUAL, CONCURRENT }

    private final Map<String, Long> counters;

    public VectorClock() {
        this(Map.of());
    }

    private VectorClock(Map<String, Long> counters) {
        this.counters = Map.copyOf(counters);
    }

    /** Node records a local event. */
    public VectorClock increment(String nodeId) {
        Map<String, Long> copy = new TreeMap<>(counters);
        copy.merge(nodeId, 1L, Long::sum);
        return new VectorClock(copy);
    }

    /** Element-wise max, then the receiver ticks: "I have now seen everything the sender saw". */
    public VectorClock merge(VectorClock other, String receiverNode) {
        Map<String, Long> copy = new TreeMap<>(counters);
        other.counters.forEach((node, n) -> copy.merge(node, n, Math::max));
        return new VectorClock(copy).increment(receiverNode);
    }

    public long get(String nodeId) {
        return counters.getOrDefault(nodeId, 0L);
    }

    /** How this clock relates to {@code other}. */
    public Ordering compare(VectorClock other) {
        boolean someLess = false;
        boolean someGreater = false;
        Set<String> nodes = new HashSet<>(counters.keySet());
        nodes.addAll(other.counters.keySet());
        for (String node : nodes) {
            long mine = get(node);
            long theirs = other.get(node);
            if (mine < theirs) someLess = true;
            if (mine > theirs) someGreater = true;
        }
        if (someLess && someGreater) return Ordering.CONCURRENT;
        if (someLess) return Ordering.BEFORE;
        if (someGreater) return Ordering.AFTER;
        return Ordering.EQUAL;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof VectorClock v && counters.equals(v.counters);
    }

    @Override
    public int hashCode() {
        return counters.hashCode();
    }

    @Override
    public String toString() {
        return new TreeMap<>(counters).toString();
    }
}
