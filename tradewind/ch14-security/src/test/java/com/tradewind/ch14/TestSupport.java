package com.tradewind.ch14;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;

/** Shared helpers: a controllable clock and an "attacker" that signs arbitrary tokens. */
final class TestSupport {
    private TestSupport() {}

    static final class MutableClock extends Clock {
        private Instant now;
        MutableClock(Instant start) { this.now = start; }
        void advance(Duration d) { now = now.plus(d); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    static final Instant T0 = Instant.parse("2026-01-01T12:00:00Z");

    static byte[] secret(char c) {
        return String.valueOf(c).repeat(32).getBytes(StandardCharsets.UTF_8);
    }

    static String b64(String s) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    /** Build a token from raw JSON parts, signed with HMAC-SHA256 under the given key (what an attacker with the key, or a bug, could do). */
    static String forge(String headerJson, String payloadJson, byte[] key) {
        String input = b64(headerJson) + "." + b64(payloadJson);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            byte[] sig = mac.doFinal(input.getBytes(StandardCharsets.US_ASCII));
            return input + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(sig);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static String payload(long exp, long nbf, String iss, String aud) {
        return "{\"iss\":\"" + iss + "\",\"sub\":\"alice\",\"aud\":\"" + aud + "\",\"nbf\":" + nbf
                + ",\"exp\":" + exp + ",\"scope\":\"orders:read\",\"roles\":\"\"}";
    }
}
