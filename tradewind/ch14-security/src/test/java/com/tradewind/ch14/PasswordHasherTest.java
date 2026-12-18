package com.tradewind.ch14;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class PasswordHasherTest {
    // Low iteration counts keep the suite fast; the production default must be far higher (OWASP: 600k for PBKDF2-SHA256).
    private static Supplier<byte[]> countingSalts() {
        var n = new AtomicInteger();
        return () -> { byte[] b = new byte[16]; b[0] = (byte) n.incrementAndGet(); return b; };
    }

    @Test
    void correctPasswordVerifiesWrongOneDoesNot() {
        var h = new PasswordHasher(1_000, countingSalts());
        String stored = h.hash("correct horse".toCharArray());
        assertThat(h.verify("correct horse".toCharArray(), stored)).isTrue();
        assertThat(h.verify("Correct horse".toCharArray(), stored)).isFalse();
    }

    @Test
    void sameWordDifferentSaltDifferentHash() {
        var h = new PasswordHasher(1_000, countingSalts());
        String a = h.hash("hunter2".toCharArray());
        String b = h.hash("hunter2".toCharArray());
        // Identical passwords must not be visible as identical rows, and one rainbow table cannot cover all users.
        assertThat(a).isNotEqualTo(b);
        assertThat(h.verify("hunter2".toCharArray(), a)).isTrue();
        assertThat(h.verify("hunter2".toCharArray(), b)).isTrue();
    }

    @Test
    void storedFormatCarriesAlgorithmAndIterations() {
        var h = new PasswordHasher(1_234, countingSalts());
        assertThat(h.hash("x".toCharArray())).startsWith("pbkdf2-sha256$1234$");
    }

    @Test
    void oldIterationCountTriggersRehashAndStillVerifies() {
        var oldPolicy = new PasswordHasher(1_000, countingSalts());
        var newPolicy = new PasswordHasher(5_000, countingSalts());
        String legacy = oldPolicy.hash("s3cret".toCharArray());

        assertThat(newPolicy.needsRehash(legacy)).isTrue();
        // Verification uses the count stored in the record, so legacy users can still log in.
        assertThat(newPolicy.verify("s3cret".toCharArray(), legacy)).isTrue();

        // The login flow then upgrades the record while it has the plaintext in hand.
        String upgraded = newPolicy.hash("s3cret".toCharArray());
        assertThat(newPolicy.needsRehash(upgraded)).isFalse();
        assertThat(upgraded).contains("$5000$");
    }

    @Test
    void malformedStoredValueFailsClosed() {
        var h = new PasswordHasher(1_000, countingSalts());
        assertThat(h.verify("x".toCharArray(), "plaintext")).isFalse();
        assertThat(h.verify("x".toCharArray(), "md5$1$aa$bb")).isFalse();
    }

    @Test
    void secureSaltIsRandomAndSixteenBytes() {
        var s = PasswordHasher.secureSalt();
        byte[] a = s.get(), b = s.get();
        assertThat(a).hasSize(16);
        assertThat(a).isNotEqualTo(b);
    }
}
