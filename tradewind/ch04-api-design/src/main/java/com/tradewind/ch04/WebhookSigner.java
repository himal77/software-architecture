package com.tradewind.ch04;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.util.HexFormat;

/**
 * Produces {@code Tradewind-Signature: t=<epoch seconds>,v1=<hex hmac>}.
 *
 * <p>The HMAC covers {@code timestamp + "." + body}. Signing the body alone proves origin and
 * integrity but NOT freshness: an attacker who captures one valid request can replay it forever.
 * Putting the timestamp inside the signed material lets the receiver enforce a replay window, and
 * stops the attacker from "refreshing" an old request by editing the header.
 */
public final class WebhookSigner {

    static final String ALGORITHM = "HmacSHA256";

    private final byte[] secret;
    private final Clock clock;

    public WebhookSigner(byte[] secret, Clock clock) {
        this.secret = secret.clone();
        this.clock = clock;
    }

    public String sign(String body) {
        long t = clock.instant().getEpochSecond();
        return "t=" + t + ",v1=" + HexFormat.of().formatHex(hmac(secret, t + "." + body));
    }

    static byte[] hmac(byte[] secret, String signedPayload) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret, ALGORITHM));
            return mac.doFinal(signedPayload.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e); // HmacSHA256 is mandatory in every JRE
        }
    }
}
