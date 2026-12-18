package com.tradewind.ch10;

/**
 * Snapshot whenever the stream crosses a multiple of N. Using "crossed" rather than "version % N == 0"
 * matters: one command can append several events and jump straight over the boundary.
 */
public record SnapshotPolicy(int every) {
    public SnapshotPolicy {
        if (every <= 0) throw new IllegalArgumentException("every must be positive");
    }

    public boolean shouldSnapshot(long versionBefore, long versionAfter) {
        return versionAfter / every > versionBefore / every;
    }
}
