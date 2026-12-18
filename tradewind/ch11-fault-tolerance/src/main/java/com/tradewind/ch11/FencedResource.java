package com.tradewind.ch11;

import java.util.ArrayList;
import java.util.List;

/**
 * A storage resource that protects itself. The lease cannot do this: a leader that was paused past its
 * expiry still believes it leads and will happily write. The RESOURCE, which sees every writer, remembers the
 * highest token and refuses anything older. This is the fix for the classic pause-and-wake split brain.
 */
public final class FencedResource<T> {

    public static class StaleTokenException extends RuntimeException {
        public StaleTokenException(long presented, long highestSeen) {
            super("fencing token " + presented + " is older than " + highestSeen);
        }
    }

    private long highestToken = 0;
    private final List<T> accepted = new ArrayList<>();
    private int rejected = 0;

    public synchronized void write(long token, T value) {
        if (token < highestToken) {
            rejected++;
            throw new StaleTokenException(token, highestToken);
        }
        highestToken = token;
        accepted.add(value);
    }

    public synchronized List<T> accepted() { return List.copyOf(accepted); }

    public synchronized int rejectedCount() { return rejected; }
}
