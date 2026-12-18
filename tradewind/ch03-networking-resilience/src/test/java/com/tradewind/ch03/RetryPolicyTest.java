package com.tradewind.ch03;

import com.tradewind.ch03.Exceptions.CircuitOpenException;
import com.tradewind.ch03.Exceptions.TransientException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RetryPolicyTest {

    /** Random that always returns the same fraction: pins "where in the jitter window" the delay lands. */
    static Random fixed(double v) {
        return new Random() {
            @Override public double nextDouble() { return v; }
        };
    }

    private final FakeClock clock = new FakeClock();
    private final List<Duration> sleeps = new ArrayList<>();
    private final Sleeper recording = sleeps::add;

    private RetryPolicy policy(int attempts, Random random, RetryBudget budget) {
        return new RetryPolicy(attempts, Duration.ofMillis(100), Duration.ofMillis(500), random, recording,
                ResilientCall.DOWNSTREAM_FAILURE, budget);
    }

    @Test
    void ceilingDoublesEachRetryAndIsCapped() {
        RetryPolicy p = policy(6, fixed(0.5), null);
        assertThat(p.backoffCeiling(1)).isEqualTo(Duration.ofMillis(100));
        assertThat(p.backoffCeiling(2)).isEqualTo(Duration.ofMillis(200));
        assertThat(p.backoffCeiling(3)).isEqualTo(Duration.ofMillis(400));
        assertThat(p.backoffCeiling(4)).isEqualTo(Duration.ofMillis(500));   // 800 capped
        assertThat(p.backoffCeiling(60)).isEqualTo(Duration.ofMillis(500));  // no overflow on huge n
    }

    @Test
    void everyActualDelayStaysInsideItsFullJitterWindow() {
        for (double fraction : new double[] {0.0, 0.25, 0.999}) {
            sleeps.clear();
            RetryPolicy p = policy(5, fixed(fraction), null);
            assertThatThrownBy(() -> p.execute(() -> { throw new TransientException("x"); }, Deadline.unbounded(clock)))
                    .isInstanceOf(TransientException.class);

            assertThat(sleeps).hasSize(4);                                    // 5 attempts => 4 waits
            for (int i = 0; i < sleeps.size(); i++) {
                assertThat(sleeps.get(i)).isLessThanOrEqualTo(p.backoffCeiling(i + 1));
            }
        }
        // Full jitter really can be 0: it is the WINDOW that grows, not a floor.
        RetryPolicy p = policy(2, fixed(0.0), null);
        sleeps.clear();
        assertThatThrownBy(() -> p.execute(() -> { throw new TransientException("x"); }, Deadline.unbounded(clock)));
        assertThat(sleeps).containsExactly(Duration.ZERO);
    }

    @Test
    void succeedsOnALaterAttempt() {
        AtomicInteger calls = new AtomicInteger();
        String result = policy(4, fixed(0.5), null).execute(() -> {
            if (calls.incrementAndGet() < 3) throw new TransientException("blip");
            return "ok";
        }, Deadline.unbounded(clock));

        assertThat(result).isEqualTo("ok");
        assertThat(calls.get()).isEqualTo(3);
        assertThat(sleeps).hasSize(2);
    }

    @Test
    void nonRetryableFailuresAreNotRetried() {
        AtomicInteger calls = new AtomicInteger();
        assertThatThrownBy(() -> policy(5, fixed(0.5), null).execute(() -> {
            calls.incrementAndGet();
            throw new IllegalStateException("insufficient funds");
        }, Deadline.unbounded(clock))).isInstanceOf(IllegalStateException.class);

        assertThat(calls.get()).isEqualTo(1);
        assertThat(sleeps).isEmpty();
    }

    @Test
    void doesNotRetryWhenTheBackoffWouldOutlastTheDeadline() {
        AtomicInteger calls = new AtomicInteger();
        Deadline almostOver = Deadline.after(clock, Duration.ofMillis(50));   // less than the first delay ceiling

        assertThatThrownBy(() -> policy(5, fixed(0.999), null).execute(() -> {
            calls.incrementAndGet();
            throw new TransientException("x");
        }, almostOver)).isInstanceOf(TransientException.class);

        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void retryBudgetPreventsARetryStorm() {
        // 100 callers hit a dead dependency. Each is allowed 4 attempts.
        AtomicInteger withoutBudget = new AtomicInteger();
        RetryPolicy unlimited = policy(4, fixed(0.1), null);
        for (int i = 0; i < 100; i++) {
            assertThatThrownBy(() -> unlimited.execute(() -> {
                withoutBudget.incrementAndGet();
                throw new TransientException("down");
            }, Deadline.unbounded(clock)));
        }

        AtomicInteger withBudget = new AtomicInteger();
        RetryPolicy budgeted = policy(4, fixed(0.1), new RetryBudget(10, 5));   // retries <= ~10% of requests
        for (int i = 0; i < 100; i++) {
            assertThatThrownBy(() -> budgeted.execute(() -> {
                withBudget.incrementAndGet();
                throw new TransientException("down");
            }, Deadline.unbounded(clock)));
        }

        assertThat(withoutBudget.get()).isEqualTo(400);            // 4x load on a dependency that is already down
        assertThat(withBudget.get()).isBetween(100, 110);          // 100 first attempts + at most 10 retries
    }

    @Test
    void circuitOpenIsNeverRetried() {
        AtomicInteger calls = new AtomicInteger();
        assertThatThrownBy(() -> policy(5, fixed(0.5), null).execute(() -> {
            calls.incrementAndGet();
            throw new CircuitOpenException("wallet");
        }, Deadline.unbounded(clock))).isInstanceOf(CircuitOpenException.class);
        assertThat(calls.get()).isEqualTo(1);
    }
}
