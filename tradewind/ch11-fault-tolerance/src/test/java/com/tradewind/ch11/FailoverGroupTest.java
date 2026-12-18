package com.tradewind.ch11;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class FailoverGroupTest {

    private final MutableClock clock = new MutableClock();
    private final FailoverGroup group =
            new FailoverGroup(clock, Duration.ofSeconds(15), List.of("n1", "n2", "n3"));

    private void beat(String... nodes) {
        for (var n : nodes) group.heartbeat(n);
    }

    @Test
    void primaryStaysWhileItKeepsHeartbeating() {
        for (int i = 0; i < 5; i++) {
            clock.advance(Duration.ofSeconds(5));
            beat("n1", "n2", "n3");
            assertThat(group.evaluate()).contains("n1");
        }
        assertThat(group.epoch()).isEqualTo(1);
    }

    @Test
    void aReplicaIsPromotedAfterThePrimaryMissesHeartbeats() {
        clock.advance(Duration.ofSeconds(10));
        beat("n2", "n3");
        assertThat(group.evaluate()).contains("n1"); // 10s of silence is within the 15s tolerance

        clock.advance(Duration.ofSeconds(10));       // n1 silent for 20s
        beat("n2", "n3");

        assertThat(group.evaluate()).isPresent().get().isIn("n2", "n3");
        assertThat(group.epoch()).isEqualTo(2);
    }

    @Test
    void theHealthyReplicaWithTheFreshestHeartbeatWins() {
        clock.advance(Duration.ofSeconds(10));
        beat("n2");
        clock.advance(Duration.ofSeconds(5));
        beat("n3");
        clock.advance(Duration.ofSeconds(1)); // n1 silent 16s (down); n2 silent 6s; n3 silent 1s

        assertThat(group.evaluate()).contains("n3");
    }

    @Test
    void aRecoveredOldPrimaryDoesNotStealTheRoleBack() {
        clock.advance(Duration.ofSeconds(20));
        beat("n2", "n3");
        group.evaluate();
        String newPrimary = group.primary().orElseThrow();

        beat("n1"); // n1 is back
        group.evaluate();

        assertThat(group.primary()).contains(newPrimary);
        assertThat(group.isHealthy("n1")).isTrue();
        assertThat(group.epoch()).isEqualTo(2);
    }

    @Test
    void withNoHealthyNodeThereIsNoPrimary() {
        clock.advance(Duration.ofMinutes(5));

        assertThat(group.evaluate()).isEmpty();
    }
}
