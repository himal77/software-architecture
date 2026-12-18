package com.tradewind.ch08;

/** A strategy that chooses a backend. The key is only used by affinity strategies (may be null). */
public interface LoadBalancer {
    Backend pick(String key);

    default Backend pick() { return pick(null); }
}
