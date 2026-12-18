package com.tradewind.ch09;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Consistent hash ring with virtual nodes. Keys and nodes are hashed onto the same 64-bit circle; a
 * key belongs to the first node point clockwise. Adding a node only claims the arcs just before its
 * points, so about 1/(N+1) of keys move, all of them TO the new node, instead of ~everything.
 *
 * <p>Virtual nodes (many points per physical node) exist because a single point per node gives wildly
 * uneven arcs; the load imbalance shrinks roughly with 1/sqrt(vnodes). They also spread a failed
 * node's keys over many survivors rather than dumping them on one neighbour (cascade failure).
 */
public final class ConsistentHashRing implements ShardRouter {
    private final int vnodes;
    private final TreeMap<Long, String> ring = new TreeMap<>();
    private final Set<String> nodes = new LinkedHashSet<>();

    public ConsistentHashRing(int vnodes) {
        if (vnodes < 1) throw new IllegalArgumentException("vnodes must be >= 1");
        this.vnodes = vnodes;
    }

    public void addNode(String node) {
        if (!nodes.add(node)) return;
        for (int i = 0; i < vnodes; i++) ring.put(Hashing.hash64(node + "#vn" + i), node);
    }

    public void removeNode(String node) {
        if (!nodes.remove(node)) return;
        for (int i = 0; i < vnodes; i++) ring.remove(Hashing.hash64(node + "#vn" + i));
    }

    public Set<String> nodes() { return Set.copyOf(nodes); }

    @Override
    public String shardFor(String key) {
        if (ring.isEmpty()) throw new IllegalStateException("ring is empty");
        Map.Entry<Long, String> e = ring.ceilingEntry(Hashing.hash64(key));
        return (e != null ? e : ring.firstEntry()).getValue(); // wrap around the circle
    }

    /**
     * The replica set: walk clockwise collecting DISTINCT physical nodes. Skipping repeats is essential,
     * otherwise two "replicas" could be virtual nodes of the same machine and one failure loses both.
     */
    public List<String> replicasFor(String key, int count) {
        if (ring.isEmpty()) throw new IllegalStateException("ring is empty");
        int want = Math.min(count, nodes.size());
        Set<String> out = new LinkedHashSet<>();
        long h = Hashing.hash64(key);
        for (String n : ring.tailMap(h, true).values()) { if (out.size() == want) break; out.add(n); }
        for (String n : ring.values()) { if (out.size() == want) break; out.add(n); }
        return new ArrayList<>(out);
    }
}
