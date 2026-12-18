package com.tradewind.ch14;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.function.Supplier;

/**
 * PBKDF2-HMAC-SHA256 with a per-user salt. Stored format: {@code pbkdf2-sha256$iterations$salt$hash}.
 * The iteration count lives IN the record so the work factor can be raised later without breaking old
 * hashes: verify with the stored count, then re-hash at login if {@link #needsRehash} says so.
 * (bcrypt/scrypt/Argon2 are preferable where available; PBKDF2 is what the JDK ships and is FIPS-friendly.)
 */
public final class PasswordHasher {
    private static final String PREFIX = "pbkdf2-sha256";
    private static final int KEY_BITS = 256;

    private final int iterations;
    private final Supplier<byte[]> saltSource; // injected so tests are deterministic; production passes secureSalt()

    public PasswordHasher(int iterations, Supplier<byte[]> saltSource) {
        if (iterations < 1) throw new IllegalArgumentException("iterations");
        this.iterations = iterations;
        this.saltSource = saltSource;
    }

    public static Supplier<byte[]> secureSalt() {
        var rnd = new java.security.SecureRandom();
        return () -> { byte[] b = new byte[16]; rnd.nextBytes(b); return b; };
    }

    public String hash(char[] password) {
        byte[] salt = saltSource.get();
        return format(iterations, salt, derive(password, salt, iterations));
    }

    public boolean verify(char[] password, String stored) {
        String[] p = stored.split("\\$");
        if (p.length != 4 || !PREFIX.equals(p[0])) return false;
        int it = Integer.parseInt(p[1]);
        byte[] salt = Base64.getDecoder().decode(p[2]);
        byte[] want = Base64.getDecoder().decode(p[3]);
        return MessageDigest.isEqual(want, derive(password, salt, it)); // constant-time compare
    }

    /** True when the stored hash was made with fewer iterations than today's policy. */
    public boolean needsRehash(String stored) {
        return Integer.parseInt(stored.split("\\$")[1]) < iterations;
    }

    private static String format(int it, byte[] salt, byte[] hash) {
        return PREFIX + "$" + it + "$" + Base64.getEncoder().encodeToString(salt)
                + "$" + Base64.getEncoder().encodeToString(hash);
    }

    private static byte[] derive(char[] password, byte[] salt, int it) {
        var spec = new PBEKeySpec(password, salt, it, KEY_BITS);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        } finally {
            spec.clearPassword();
        }
    }
}
