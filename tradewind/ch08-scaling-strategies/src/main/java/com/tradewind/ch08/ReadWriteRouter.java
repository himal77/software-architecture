package com.tradewind.ch08;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Sends writes to the primary and reads to replicas, honouring read-your-writes.
 *
 * <p>Replication is asynchronous, so a replica can be behind. Each write returns a log position (like a
 * Postgres LSN). A session remembers the position of its last write, and a read may only use a replica
 * whose applied position has reached it; otherwise it falls back to the primary. This gives users
 * "I just changed it and I see it" without sending ALL reads to the primary, and it needs no clocks or
 * guessed lag bounds, so it is also immune to clock skew.
 */
public final class ReadWriteRouter {
    public static final String PRIMARY = "primary";

    private final List<String> replicas;
    private final Map<String, Long> applied = new LinkedHashMap<>();
    private final Map<String, Long> sessionToken = new HashMap<>();
    private long primaryPosition = 0;
    private int next = 0;

    public ReadWriteRouter(List<String> replicas) {
        this.replicas = List.copyOf(replicas);
        replicas.forEach(r -> applied.put(r, 0L));
    }

    /** Route a write: always the primary. Returns the position the session must see before reading a replica. */
    public synchronized long write(String session) {
        primaryPosition++;
        sessionToken.put(session, primaryPosition);
        return primaryPosition;
    }

    /** Replication progress report from a replica (monotonic: never moves backwards). */
    public synchronized void replicaApplied(String replica, long position) {
        applied.merge(replica, position, Math::max);
    }

    public synchronized long lag(String replica) { return primaryPosition - applied.get(replica); }

    /** Route a read: a caught-up replica if one exists, else the primary. */
    public synchronized String read(String session) {
        long needed = sessionToken.getOrDefault(session, 0L);
        for (int i = 0; i < replicas.size(); i++) {
            String r = replicas.get(next);
            next = (next + 1) % replicas.size();
            if (applied.get(r) >= needed) return r;
        }
        return PRIMARY;
    }
}
