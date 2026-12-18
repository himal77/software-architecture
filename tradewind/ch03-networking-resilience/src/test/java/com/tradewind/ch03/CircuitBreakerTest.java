package com.tradewind.ch03;

import com.tradewind.ch03.CircuitBreaker.State;
import com.tradewind.ch03.Exceptions.CircuitOpenException;
import com.tradewind.ch03.Exceptions.TransientException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CircuitBreakerTest {

    private final FakeClock clock = new FakeClock();
    private final CircuitBreaker breaker = new CircuitBreaker("wallet", 3, Duration.ofSeconds(30), clock,
            ResilientCall.DOWNSTREAM_FAILURE);
    private final AtomicInteger downstreamCalls = new AtomicInteger();

    private void fail() {
        assertThatThrownBy(() -> breaker.call(() -> {
            downstreamCalls.incrementAndGet();
            throw new TransientException("wallet down");
        })).isInstanceOf(TransientException.class);
    }

    @Test
    void opensAfterThresholdConsecutiveFailuresAndThenFailsFastWithoutCallingDownstream() {
        fail(); fail();
        assertThat(breaker.state()).isEqualTo(State.CLOSED);
        fail();
        assertThat(breaker.state()).isEqualTo(State.OPEN);

        int before = downstreamCalls.get();
        assertThatThrownBy(() -> breaker.call(() -> "x")).isInstanceOf(CircuitOpenException.class);
        assertThat(downstreamCalls.get()).isEqualTo(before);
    }

    @Test
    void aSuccessResetsTheConsecutiveFailureCount() {
        fail(); fail();
        breaker.call(() -> "ok");
        fail(); fail();
        assertThat(breaker.state()).isEqualTo(State.CLOSED);   // 2 + 2 failures, but never 3 in a row
    }

    @Test
    void halfOpensAfterTheWaitAndClosesOnASuccessfulProbe() {
        fail(); fail(); fail();
        clock.advance(Duration.ofSeconds(29));
        assertThat(breaker.state()).isEqualTo(State.OPEN);
        clock.advance(Duration.ofSeconds(1));
        assertThat(breaker.state()).isEqualTo(State.HALF_OPEN);

        assertThat(breaker.call(() -> "pong")).isEqualTo("pong");
        assertThat(breaker.state()).isEqualTo(State.CLOSED);
    }

    @Test
    void aFailedProbeReopensForAFullWaitPeriod() {
        fail(); fail(); fail();
        clock.advance(Duration.ofSeconds(30));
        fail();                                                // the probe fails
        assertThat(breaker.state()).isEqualTo(State.OPEN);

        clock.advance(Duration.ofSeconds(29));
        assertThat(breaker.state()).isEqualTo(State.OPEN);     // the wait restarted from the probe failure
    }

    @Test
    void onlyOneProbeIsAllowedWhileHalfOpen() {
        fail(); fail(); fail();
        clock.advance(Duration.ofSeconds(30));

        // While the probe is still running, any other caller is rejected instead of also probing.
        String result = breaker.call(() -> {
            assertThatThrownBy(() -> breaker.call(() -> "second probe")).isInstanceOf(CircuitOpenException.class);
            return "probe done";
        });
        assertThat(result).isEqualTo("probe done");
        assertThat(breaker.state()).isEqualTo(State.CLOSED);
    }

    @Test
    void businessRejectionsDoNotTripTheBreaker() {
        for (int i = 0; i < 10; i++) {
            assertThatThrownBy(() -> breaker.call(() -> { throw new IllegalStateException("insufficient funds"); }))
                    .isInstanceOf(IllegalStateException.class);
        }
        assertThat(breaker.state()).isEqualTo(State.CLOSED);
    }
}
