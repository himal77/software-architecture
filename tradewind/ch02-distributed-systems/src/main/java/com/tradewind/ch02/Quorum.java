package com.tradewind.ch02;

/**
 * Replication arithmetic: with N replicas, a write acknowledged by W and a read consulting R, the read set and
 * write set must overlap (R + W > N) for a read to see the latest write. This is also the CP/AP dial:
 * raising W and R buys consistency and costs availability.
 */
public record Quorum(int n, int w, int r) {

    public Quorum {
        if (n < 1 || w < 1 || r < 1 || w > n || r > n) {
            throw new IllegalArgumentException("need 1 <= w,r <= n");
        }
    }

    public boolean readsSeeLatestWrite() {
        return r + w > n;
    }

    /** Unreachable replicas writes survive; with W == N one dead node blocks every write (pure CP). */
    public int writeFailuresTolerated() {
        return n - w;
    }

    public int readFailuresTolerated() {
        return n - r;
    }

    /** Raft/etcd-style majority: why clusters have 3, 5 or 7 nodes. Even sizes add cost, not tolerance. */
    public static int majority(int clusterSize) {
        return clusterSize / 2 + 1;
    }

    public static int crashesTolerated(int clusterSize) {
        return clusterSize - majority(clusterSize);
    }
}
