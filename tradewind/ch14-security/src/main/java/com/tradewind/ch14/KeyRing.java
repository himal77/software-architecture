package com.tradewind.ch14;

import javax.crypto.spec.SecretKeySpec;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Signing keys addressed by {@code kid}. Rotation = add a new key and make it active; old keys keep
 * VERIFYING until retired, so tokens already in flight do not all fail at the instant of rotation.
 * Retirement is a separate, later step, bounded by the longest token lifetime.
 */
public final class KeyRing {
    private final Map<String, SecretKeySpec> keys = new LinkedHashMap<>();
    private String activeKid;

    public synchronized void add(String kid, byte[] secret) {
        // RFC 7518: an HS256 key must be at least as long as the hash output (256 bits).
        if (secret.length < 32) throw new IllegalArgumentException("HS256 key must be >= 32 bytes");
        if (keys.containsKey(kid)) throw new IllegalArgumentException("kid already used: " + kid);
        keys.put(kid, new SecretKeySpec(secret.clone(), "HmacSHA256"));
    }

    /** Signing always uses the active key; verification accepts any non-retired key. */
    public synchronized void activate(String kid) {
        if (!keys.containsKey(kid)) throw new IllegalArgumentException("unknown kid " + kid);
        activeKid = kid;
    }

    public synchronized void retire(String kid) {
        if (kid.equals(activeKid)) throw new IllegalStateException("cannot retire the active key");
        keys.remove(kid);
    }

    public synchronized String activeKid() {
        if (activeKid == null) throw new IllegalStateException("no active key");
        return activeKid;
    }

    public synchronized Optional<SecretKeySpec> find(String kid) {
        return Optional.ofNullable(keys.get(kid));
    }
}
