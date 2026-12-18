package com.tradewind.ch04;

import com.tradewind.ch04.Fixtures.MutableClock;
import com.tradewind.ch04.WebhookVerifier.Result;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class WebhookTest {

    private static final byte[] SECRET = "whsec_test_secret".getBytes(StandardCharsets.UTF_8);
    private static final String BODY = "{\"type\":\"com.tradewind.order.placed\",\"orderId\":\"o-1\"}";

    private final MutableClock senderClock = new MutableClock(Instant.parse("2026-01-15T10:00:00Z"));
    private final MutableClock receiverClock = new MutableClock(Instant.parse("2026-01-15T10:00:00Z"));
    private final WebhookSigner signer = new WebhookSigner(SECRET, senderClock);
    private final WebhookVerifier verifier = new WebhookVerifier(SECRET, receiverClock, Duration.ofMinutes(5));

    @Test
    void genuineFreshWebhookIsAccepted() {
        assertThat(verifier.verify(signer.sign(BODY), BODY)).isEqualTo(Result.VALID);
    }

    @Test
    void tamperedBodyIsRejected() {
        String header = signer.sign(BODY);
        String tampered = BODY.replace("o-1", "o-2");
        assertThat(verifier.verify(header, tampered)).isEqualTo(Result.BAD_SIGNATURE);
    }

    @Test
    void wrongSecretIsRejected() {
        var attacker = new WebhookSigner("guess".getBytes(StandardCharsets.UTF_8), senderClock);
        assertThat(verifier.verify(attacker.sign(BODY), BODY)).isEqualTo(Result.BAD_SIGNATURE);
    }

    @Test
    void replayOfAnOldCapturedRequestIsRejectedByTheTimeWindow() {
        String captured = signer.sign(BODY);
        receiverClock.advanceSeconds(Duration.ofMinutes(5).getSeconds() + 1);
        // Signature is still cryptographically valid; only the window stops the replay.
        assertThat(verifier.verify(captured, BODY)).isEqualTo(Result.TIMESTAMP_OUT_OF_WINDOW);
    }

    @Test
    void attackerCannotRefreshAnOldRequestByEditingTheTimestamp() {
        String captured = signer.sign(BODY);
        receiverClock.advanceSeconds(3600);
        long fresh = receiverClock.instant().getEpochSecond();
        String sig = captured.substring(captured.indexOf("v1="));
        // Because t is part of the signed payload, a new t invalidates the old MAC.
        assertThat(verifier.verify("t=" + fresh + "," + sig, BODY)).isEqualTo(Result.BAD_SIGNATURE);
    }

    @Test
    void requestStampedInTheFarFutureIsAlsoRejected() {
        senderClock.advanceSeconds(3600); // sender clock is an hour ahead
        assertThat(verifier.verify(signer.sign(BODY), BODY)).isEqualTo(Result.TIMESTAMP_OUT_OF_WINDOW);
    }

    @Test
    void requestAtTheEdgeOfTheWindowIsStillAccepted() {
        String header = signer.sign(BODY);
        receiverClock.advanceSeconds(Duration.ofMinutes(5).getSeconds());
        assertThat(verifier.verify(header, BODY)).isEqualTo(Result.VALID);
    }

    @Test
    void garbageHeadersAreReportedAsMalformedNotAsExceptions() {
        assertThat(verifier.verify("", BODY)).isEqualTo(Result.MALFORMED_HEADER);
        assertThat(verifier.verify("t=abc,v1=00", BODY)).isEqualTo(Result.MALFORMED_HEADER);
        assertThat(verifier.verify("t=1,v1=zz", BODY)).isEqualTo(Result.MALFORMED_HEADER);
        assertThat(verifier.verify("v1=00,t=1", BODY)).isEqualTo(Result.MALFORMED_HEADER);
        assertThat(verifier.verify(null, BODY)).isEqualTo(Result.MALFORMED_HEADER);
    }

    @Test
    void sameBodyAtDifferentTimesProducesDifferentSignatures() {
        String first = signer.sign(BODY);
        senderClock.advanceSeconds(1);
        assertThat(signer.sign(BODY)).isNotEqualTo(first);
    }
}
