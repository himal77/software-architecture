package com.tradewind.ch14;

import com.tradewind.ch14.TestSupport.MutableClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Set;

import static com.tradewind.ch14.TestSupport.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {
    MutableClock clock;
    KeyRing ring;
    JwtService jwt;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(T0);
        ring = new KeyRing();
        ring.add("k1", secret('a'));
        ring.activate("k1");
        jwt = new JwtService(ring, clock, "tradewind-auth", "tradewind-orders", Duration.ofSeconds(30), Duration.ofMinutes(15));
    }

    private long now() { return T0.getEpochSecond(); }

    @Test
    void roundTripPreservesClaims() {
        String t = jwt.issue("alice", Set.of("orders:read", "orders:write"), Set.of("TRADER"));
        Claims c = jwt.verify(t);
        assertThat(c.subject()).isEqualTo("alice");
        assertThat(c.scopes()).containsExactlyInAnyOrder("orders:read", "orders:write");
        assertThat(c.roles()).containsExactly("TRADER");
        assertThat(c.expiresAt()).isEqualTo(T0.plus(Duration.ofMinutes(15)));
    }

    @Test
    void algNoneIsRejected() {
        String forged = b64("{\"alg\":\"none\",\"typ\":\"JWT\",\"kid\":\"k1\"}") + "."
                + b64(payload(now() + 600, now(), "tradewind-auth", "tradewind-orders")) + ".";
        assertThatThrownBy(() -> jwt.verify(forged)).isInstanceOf(JwtException.class);
        // Variant: keep a non-empty (garbage) signature so the "empty signature" shortcut is not what saves us.
        String forged2 = b64("{\"alg\":\"none\",\"kid\":\"k1\"}") + "."
                + b64(payload(now() + 600, now(), "tradewind-auth", "tradewind-orders")) + ".AAAA";
        assertThatThrownBy(() -> jwt.verify(forged2)).hasMessageContaining("algorithm");
    }

    @Test
    void algorithmDifferentFromServerExpectationIsRejectedEvenWithValidMac() {
        // Attacker (or a misconfigured client) labels the token HS512 while using a real key: the server decides the alg.
        String t = forge("{\"alg\":\"HS512\",\"kid\":\"k1\"}", payload(now() + 600, now(), "tradewind-auth", "tradewind-orders"), secret('a'));
        assertThatThrownBy(() -> jwt.verify(t)).hasMessageContaining("algorithm");
    }

    @Test
    void tamperedPayloadIsRejected() {
        String good = jwt.issue("alice", Set.of("orders:read"), Set.of());
        String[] p = good.split("\\.");
        String evil = b64(payload(now() + 600, now(), "tradewind-auth", "tradewind-orders").replace("\"roles\":\"\"", "\"roles\":\"ADMIN\""));
        String tampered = p[0] + "." + evil + "." + p[2]; // old signature, new claims
        assertThatThrownBy(() -> jwt.verify(tampered)).hasMessageContaining("signature");
    }

    @Test
    void tokenSignedWithUnknownSecretIsRejected() {
        String t = forge("{\"alg\":\"HS256\",\"kid\":\"k1\"}", payload(now() + 600, now(), "tradewind-auth", "tradewind-orders"), secret('z'));
        assertThatThrownBy(() -> jwt.verify(t)).hasMessageContaining("signature");
    }

    @Test
    void expiredTokenIsRejected() {
        String t = jwt.issue("alice", Set.of(), Set.of());
        clock.advance(Duration.ofMinutes(15).plusSeconds(31)); // past exp + 30 s skew
        assertThatThrownBy(() -> jwt.verify(t)).hasMessageContaining("expired");
    }

    @Test
    void smallClockSkewPastExpiryIsTolerated() {
        String t = jwt.issue("alice", Set.of(), Set.of());
        clock.advance(Duration.ofMinutes(15).plusSeconds(20)); // inside the 30 s leeway
        assertThat(jwt.verify(t).subject()).isEqualTo("alice");
    }

    @Test
    void notYetValidTokenIsRejected() {
        String t = forge("{\"alg\":\"HS256\",\"kid\":\"k1\"}", payload(now() + 3600, now() + 600, "tradewind-auth", "tradewind-orders"), secret('a'));
        assertThatThrownBy(() -> jwt.verify(t)).hasMessageContaining("not yet valid");
        clock.advance(Duration.ofSeconds(571)); // within skew of nbf
        assertThat(jwt.verify(t).subject()).isEqualTo("alice");
    }

    @Test
    void wrongAudienceIsRejected() {
        String t = forge("{\"alg\":\"HS256\",\"kid\":\"k1\"}", payload(now() + 600, now(), "tradewind-auth", "tradewind-reports"), secret('a'));
        assertThatThrownBy(() -> jwt.verify(t)).hasMessageContaining("audience");
    }

    @Test
    void wrongIssuerIsRejected() {
        String t = forge("{\"alg\":\"HS256\",\"kid\":\"k1\"}", payload(now() + 600, now(), "evil-idp", "tradewind-orders"), secret('a'));
        assertThatThrownBy(() -> jwt.verify(t)).hasMessageContaining("issuer");
    }

    @Test
    void tokenWithoutExpiryIsRejected() {
        String p = "{\"iss\":\"tradewind-auth\",\"sub\":\"alice\",\"aud\":\"tradewind-orders\"}";
        String t = forge("{\"alg\":\"HS256\",\"kid\":\"k1\"}", p, secret('a'));
        assertThatThrownBy(() -> jwt.verify(t)).hasMessageContaining("exp");
    }

    @Test
    void rotatedKeyStillVerifiesOldTokensUntilRetired() {
        String oldToken = jwt.issue("alice", Set.of("orders:read"), Set.of());
        ring.add("k2", secret('b'));
        ring.activate("k2");
        String newToken = jwt.issue("alice", Set.of("orders:read"), Set.of());

        assertThat(newToken.split("\\.")[0]).isNotEqualTo(oldToken.split("\\.")[0]); // different kid in header
        assertThat(jwt.verify(oldToken).subject()).isEqualTo("alice");
        assertThat(jwt.verify(newToken).subject()).isEqualTo("alice");
    }

    @Test
    void retiredKeyNoLongerVerifies() {
        String oldToken = jwt.issue("alice", Set.of(), Set.of());
        ring.add("k2", secret('b'));
        ring.activate("k2");
        ring.retire("k1");
        assertThatThrownBy(() -> jwt.verify(oldToken)).hasMessageContaining("key id");
    }

    @Test
    void activeKeyCannotBeRetiredAndShortKeysAreRefused() {
        assertThatThrownBy(() -> ring.retire("k1")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> ring.add("weak", "short".getBytes())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void garbageInputNeverThrowsAnythingButJwtException() {
        for (String junk : new String[]{"", "a.b", "a.b.c", "....", "!!!.???.***", "e30.e30.e30"}) {
            assertThatThrownBy(() -> jwt.verify(junk)).isInstanceOf(JwtException.class);
        }
    }
}
