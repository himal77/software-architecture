package com.tradewind.ch04;

import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;

/** Receiver side of {@link WebhookSigner}; this is what a partner bank implements. */
public final class WebhookVerifier {

    public enum Result { VALID, MALFORMED_HEADER, TIMESTAMP_OUT_OF_WINDOW, BAD_SIGNATURE }

    private final byte[] secret;
    private final Clock clock;
    private final Duration tolerance;

    public WebhookVerifier(byte[] secret, Clock clock, Duration tolerance) {
        this.secret = secret.clone();
        this.clock = clock;
        this.tolerance = tolerance;
    }

    public Result verify(String header, String body) {
        long t;
        byte[] provided;
        try {
            String[] parts = header.split(",");
            if (parts.length != 2 || !parts[0].startsWith("t=") || !parts[1].startsWith("v1=")) {
                return Result.MALFORMED_HEADER;
            }
            t = Long.parseLong(parts[0].substring(2));
            provided = HexFormat.of().parseHex(parts[1].substring(3));
        } catch (RuntimeException e) { // NPE, NumberFormat, bad hex
            return Result.MALFORMED_HEADER;
        }

        // Check the signature BEFORE the window so a forged request learns nothing about the window.
        // Compare in constant time: Arrays.equals returns at the first differing byte, and that timing
        // leak lets an attacker recover a valid MAC one byte at a time.
        byte[] expected = WebhookSigner.hmac(secret, t + "." + body);
        if (!MessageDigest.isEqual(expected, provided)) return Result.BAD_SIGNATURE;

        long skew = Math.abs(clock.instant().getEpochSecond() - t); // abs(): reject far-FUTURE stamps too
        if (skew > tolerance.getSeconds()) return Result.TIMESTAMP_OUT_OF_WINDOW;
        return Result.VALID;
    }
}
