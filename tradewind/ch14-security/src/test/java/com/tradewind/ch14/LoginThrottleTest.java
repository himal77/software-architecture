package com.tradewind.ch14;

import com.tradewind.ch14.TestSupport.MutableClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static com.tradewind.ch14.TestSupport.T0;
import static org.assertj.core.api.Assertions.assertThat;

class LoginThrottleTest {
    MutableClock clock;
    LoginThrottle throttle;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(T0);
        throttle = new LoginThrottle(clock, 3, Duration.ofSeconds(30), Duration.ofMinutes(10), Duration.ofMinutes(15));
    }

    @Test
    void locksAfterRepeatedFailuresAndBacksOff() {
        throttle.recordFailure("alice");
        throttle.recordFailure("alice");
        assertThat(throttle.retryAfter("alice")).isZero();

        throttle.recordFailure("alice");                        // 3rd failure: lock 30 s
        assertThat(throttle.retryAfter("alice")).isEqualTo(Duration.ofSeconds(30));

        clock.advance(Duration.ofSeconds(31));
        assertThat(throttle.retryAfter("alice")).isZero();
        throttle.recordFailure("alice");                        // 4th failure: lock doubles to 60 s
        assertThat(throttle.retryAfter("alice")).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void lockoutIsCapped() {
        for (int i = 0; i < 40; i++) {
            throttle.recordFailure("alice");
            clock.advance(Duration.ofSeconds(1));
        }
        assertThat(throttle.retryAfter("alice")).isLessThanOrEqualTo(Duration.ofMinutes(10));
    }

    @Test
    void successResetsTheCounter() {
        throttle.recordFailure("alice");
        throttle.recordFailure("alice");
        throttle.recordSuccess("alice");
        throttle.recordFailure("alice");
        throttle.recordFailure("alice");
        assertThat(throttle.retryAfter("alice")).isZero();
    }

    @Test
    void keysAreIndependent() {
        for (int i = 0; i < 3; i++) throttle.recordFailure("mallory-ip");
        assertThat(throttle.retryAfter("mallory-ip")).isPositive();
        assertThat(throttle.retryAfter("bob-ip")).isZero();
    }

    @Test
    void oldFailuresDecayOutsideTheWindow() {
        throttle.recordFailure("alice");
        throttle.recordFailure("alice");
        clock.advance(Duration.ofMinutes(16));
        throttle.recordFailure("alice");   // counted as the first failure of a new window
        assertThat(throttle.retryAfter("alice")).isZero();
    }
}
