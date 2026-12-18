package com.tradewind.ch09;

import java.nio.charset.StandardCharsets;

/**
 * Stable 64-bit hash. Sharding needs a hash that is identical on every JVM, version and language
 * runtime forever: Object.hashCode and (arguably) String.hashCode are not contractually stable
 * or well mixed. Changing this function later would re-home every key, so treat it as part of the data format.
 */
final class Hashing {
    private Hashing() {}

    static long hash64(String s) {
        long h = 0xcbf29ce484222325L; // FNV-1a
        for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
            h ^= (b & 0xff);
            h *= 0x100000001b3L;
        }
        // murmur3 finaliser: FNV alone avalanches poorly on similar short keys ("acct-1", "acct-2")
        h ^= h >>> 33; h *= 0xff51afd7ed558ccdL;
        h ^= h >>> 33; h *= 0xc4ceb9fe1a85ec53L;
        h ^= h >>> 33;
        return h;
    }
}
