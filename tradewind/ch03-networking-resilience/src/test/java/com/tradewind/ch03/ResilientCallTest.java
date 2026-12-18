package com.tradewind.ch03;

import com.tradewind.ch03.CircuitBreaker.State;
import com.tradewind.ch03.Exceptions.BulkheadFullException;
import com.tradewind.ch03.Exceptions.CallTimeoutException;
import com.tradewind.ch03.Exceptions.CircuitOpenException;
import com.tradewind.ch03.Exceptions.RateLimitedException;
import com.tradewind.ch03.Exceptions.TransientException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResilientCallTest {

    private final FakeClock clock = new FakeClock();
    private final List<Duration> sleeps = new ArrayList<>();
    private final AtomicInteger downstreamCalls = new AtomicInteger();
    private final CircuitBreaker breaker = new CircuitBreaker("wallet", 3, Duration.ofSeconds(30), clock,
            ResilientCall.DOWNSTREAM_FAILURE);

    private ResilientCall stack(RateLimiter limiter, int bulkheadSize) {
        RetryPolicy retry = new RetryPolicy(3, Duration.ofMillis(100), Duration.ofMillis(400),
                RetryPolicyTest.fixed(0.5), sleeps::add, ResilientCall.DOWNSTREAM_FAILURE, null);
        return new ResilientCall(new Bulkhead("wallet", bulkheadSize), limiter, breaker, retry, Duration.ofMillis(500));
    }

    private ResilientCall stack() {
        return stack(() -> true, 5);
    }

    @Test
    void transientBlipIsAbsorbedByRetryAndTheBreakerNeverNoticesIt() {
        String result = stack().call(Deadline.after(clock, Duration.ofSeconds(2)), timeout -> {
            if (downstreamCalls.incrementAndGet() == 1) throw new TransientException("blip");
            return "balance=100";
        });

        assertThat(result).isEqualTo("balance=100");
        assertThat(downstreamCalls.get()).isEqualTo(2);
        assertThat(breaker.state()).isEqualTo(State.CLOSED);
    }

    @Test
    void persistentOutageOpensTheBreakerAndLaterCallsFailFastWithoutRetriesOrDownstreamCalls() {
        ResilientCall call = stack();
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> call.call(Deadline.unbounded(clock), t -> {
                downstreamCalls.incrementAndGet();
                throw new TransientException("down");
            })).isInstanceOf(TransientException.class);
        }
        assertThat(breaker.state()).isEqualTo(State.OPEN);
        assertThat(downstreamCalls.get()).isEqualTo(9);                       // 3 logical calls x 3 attempts

        int sleepsBefore = sleeps.size();
        assertThatThrownBy(() -> call.call(Deadline.unbounded(clock), t -> {
            downstreamCalls.incrementAndGet();
            return "x";
        })).isInstanceOf(CircuitOpenException.class);
        assertThat(downstreamCalls.get()).isEqualTo(9);                       // nothing reached the dependency
        assertThat(sleeps.size()).isEqualTo(sleepsBefore);                    // and no backoff was wasted
    }

    @Test
    void breakerRecoversAfterTheWaitWhenTheDependencyIsBack() {
        ResilientCall call = stack();
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> call.call(Deadline.unbounded(clock), t -> { throw new CallTimeoutException("slow"); }));
        }
        clock.advance(Duration.ofSeconds(30));

        String answer = call.call(Deadline.unbounded(clock), t -> "recovered");
        assertThat(answer).isEqualTo("recovered");
        assertThat(breaker.state()).isEqualTo(State.CLOSED);
    }

    @Test
    void rateLimitedCallsNeverReachTheBreakerOrDownstream() {
        ResilientCall call = stack(new TokenBucketRateLimiter(1, 1, clock), 5);
        call.call(Deadline.unbounded(clock), t -> "first");

        assertThatThrownBy(() -> call.call(Deadline.unbounded(clock), t -> {
            downstreamCalls.incrementAndGet();
            return "second";
        })).isInstanceOf(RateLimitedException.class);
        assertThat(downstreamCalls.get()).isZero();
        assertThat(breaker.state()).isEqualTo(State.CLOSED);
    }

    @Test
    void bulkheadRejectionIsNotCountedAsADownstreamFailure() {
        ResilientCall call = stack(() -> true, 1);

        call.call(Deadline.unbounded(clock), t1 ->
                assertThatThrownBy(() -> call.call(Deadline.unbounded(clock), t2 -> "inner"))
                        .isInstanceOf(BulkheadFullException.class));

        assertThat(breaker.state()).isEqualTo(State.CLOSED);
    }

    @Test
    void eachAttemptGetsTheSmallerOfPerAttemptTimeoutAndWhatTheDeadlineAllows() {
        List<Duration> timeouts = new ArrayList<>();
        Deadline deadline = Deadline.after(clock, Duration.ofMillis(300));

        stack().call(deadline, timeout -> { timeouts.add(timeout); return "ok"; });

        assertThat(timeouts).containsExactly(Duration.ofMillis(300));          // not the configured 500
    }

    @Test
    void anAlreadyExpiredDeadlineIsNotRetriedAndNotCountedByTheBreaker() {
        ResilientCall call = stack();
        Deadline expired = Deadline.after(clock, Duration.ofMillis(10));
        clock.advance(Duration.ofMillis(10));

        assertThatThrownBy(() -> call.call(expired, t -> "never"))
                .isInstanceOf(Exceptions.DeadlineExceededException.class);
        assertThat(breaker.state()).isEqualTo(State.CLOSED);
    }
}
