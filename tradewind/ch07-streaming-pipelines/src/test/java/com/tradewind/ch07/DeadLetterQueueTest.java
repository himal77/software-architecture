package com.tradewind.ch07;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class DeadLetterQueueTest {
    private final DeadLetterQueue<String> dlq = new DeadLetterQueue<>();

    private static LogRecord<String> rec(long offset, String value) {
        return new LogRecord<>(0, offset, "k", value);
    }

    @Test
    void poisonMessageGoesToDlqAfterMaxAttempts() {
        int[] attempts = {0};
        var p = new RetryingProcessor<String>(r -> {
            attempts[0]++;
            throw new IllegalArgumentException("malformed payload");
        }, 3, dlq);

        assertThat(p.process(rec(0, "garbage"))).isEqualTo(RetryingProcessor.Outcome.DEAD_LETTERED);

        assertThat(attempts[0]).isEqualTo(3);
        assertThat(dlq.size()).isEqualTo(1);
        assertThat(dlq.letters().get(0).reason()).contains("IllegalArgumentException", "malformed payload");
        assertThat(dlq.letters().get(0).attempts()).isEqualTo(3);
        assertThat(dlq.letters().get(0).record().offset()).isZero();
    }

    @Test
    void transientFailureSucceedsOnRetryAndNeverReachesDlq() {
        int[] attempts = {0};
        var p = new RetryingProcessor<String>(r -> {
            if (++attempts[0] < 3) throw new IllegalStateException("timeout");
        }, 5, dlq);

        assertThat(p.process(rec(0, "ok"))).isEqualTo(RetryingProcessor.Outcome.PROCESSED);
        assertThat(attempts[0]).isEqualTo(3);
        assertThat(dlq.size()).isZero();
    }

    @Test
    void poisonMessageDoesNotBlockTheMessagesBehindIt() {
        List<String> processed = new ArrayList<>();
        var p = new RetryingProcessor<String>(r -> {
            if (r.value().equals("poison")) throw new IllegalArgumentException("bad");
            processed.add(r.value());
        }, 2, dlq);

        p.process(rec(0, "a"));
        p.process(rec(1, "poison"));
        p.process(rec(2, "b"));

        assertThat(processed).containsExactly("a", "b");
        assertThat(dlq.letters()).extracting(d -> d.record().value()).containsExactly("poison");
    }
}
