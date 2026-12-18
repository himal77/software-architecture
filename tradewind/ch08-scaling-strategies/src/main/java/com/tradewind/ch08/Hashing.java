package com.tradewind.ch08;

import java.nio.charset.StandardCharsets;

/** Stable 64-bit hash. String.hashCode is too weak/clustered for balancing and Object.hashCode is not stable. */
final class Hashing {
    private Hashing() {}

    static long hash64(String s) {
        long h = 0xcbf29ce484222325L; // FNV-1a
        for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
            h ^= (b & 0xff);
            h *= 0x100000001b3L;
        }
        // murmur3 finaliser: FNV alone has poor avalanche on short similar strings
        h ^= h >>> 33; h *= 0xff51afd7ed558ccdL;
        h ^= h >>> 33; h *= 0xc4ceb9fe1a85ec53L;
        h ^= h >>> 33;
        return h;
    }
}
