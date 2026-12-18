package com.tradewind.ch14;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.OptionalInt;

/**
 * Append-only, tamper-EVIDENT log: every entry's hash covers its content plus the previous entry's hash,
 * so changing or removing a past entry breaks every hash after it. It detects tampering, it does not
 * prevent it. Truncating the tail leaves a valid chain, so the head hash must be anchored somewhere the
 * attacker cannot write (another system, WORM storage, a periodic signed checkpoint).
 */
public final class AuditLog {
    public record Entry(long seq, Instant at, String actor, String action, String detail,
                        String prevHash, String hash) {}

    static final String GENESIS = "0".repeat(64);

    private final Clock clock;
    private final List<Entry> entries = new ArrayList<>();

    public AuditLog(Clock clock) { this.clock = clock; }

    public synchronized Entry append(String actor, String action, String detail) {
        String prev = entries.isEmpty() ? GENESIS : entries.get(entries.size() - 1).hash();
        long seq = entries.size();
        Instant at = clock.instant();
        var e = new Entry(seq, at, actor, action, detail, prev, hashOf(seq, at, actor, action, detail, prev));
        entries.add(e);
        return e;
    }

    public synchronized String headHash() {
        return entries.isEmpty() ? GENESIS : entries.get(entries.size() - 1).hash();
    }

    /** Index of the first entry that fails verification, or empty if the chain is intact. */
    public synchronized OptionalInt firstCorruptIndex() {
        String prev = GENESIS;
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            boolean ok = e.seq() == i && e.prevHash().equals(prev)
                    && e.hash().equals(hashOf(e.seq(), e.at(), e.actor(), e.action(), e.detail(), e.prevHash()));
            if (!ok) return OptionalInt.of(i);
            prev = e.hash();
        }
        return OptionalInt.empty();
    }

    public synchronized boolean verify() { return firstCorruptIndex().isEmpty(); }

    /** Verify the chain AND that it ends at the externally anchored head (detects tail truncation). */
    public synchronized boolean verify(String anchoredHead) {
        return verify() && headHash().equals(anchoredHead);
    }

    public synchronized int size() { return entries.size(); }

    /** Simulates an attacker with direct storage access; exists so tests can prove detection. */
    synchronized List<Entry> rawStorage() { return entries; }

    private static String hashOf(long seq, Instant at, String actor, String action, String detail, String prev) {
        try {
            var md = MessageDigest.getInstance("SHA-256");
            // Length-prefix every field so ("ab","c") and ("a","bc") cannot hash identically.
            for (String f : new String[]{Long.toString(seq), at.toString(), actor, action, detail, prev}) {
                byte[] b = f.getBytes(StandardCharsets.UTF_8);
                md.update(Integer.toString(b.length).getBytes(StandardCharsets.US_ASCII));
                md.update((byte) ':');
                md.update(b);
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
