package com.tradewind.ch03;

import com.tradewind.ch03.Exceptions.DeadlineExceededException;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeadlineAndBackpressureTest {

    private final FakeClock clock = new FakeClock();

    @Test
    void remainingTimeShrinksAcrossHops() {
        Deadline deadline = Deadline.after(clock, Duration.ofMillis(1000));
        Duration perHopCap = Duration.ofMillis(800);

        assertThat(deadline.timeoutFor(perHopCap)).isEqualTo(Duration.ofMillis(800));   // gateway -> trade-service
        clock.advance(Duration.ofMillis(700));
        assertThat(deadline.timeoutFor(perHopCap)).isEqualTo(Duration.ofMillis(300));   // trade-service -> wallet
        clock.advance(Duration.ofMillis(250));
        assertThat(deadline.timeoutFor(perHopCap)).isEqualTo(Duration.ofMillis(50));    // wallet -> database
    }

    @Test
    void anExpiredDeadlineFailsFastInsteadOfStartingDoomedWork() {
        Deadline deadline = Deadline.after(clock, Duration.ofMillis(100));
        clock.advance(Duration.ofMillis(100));

        assertThat(deadline.isExpired()).isTrue();
        assertThatThrownBy(() -> deadline.timeoutFor(Duration.ofSeconds(5))).isInstanceOf(DeadlineExceededException.class);
    }

    @Test
    void aFastProducerIsRefusedOnceTheBoundedQueueIsFull() {
        BackpressureQueue<Integer> queue = new BackpressureQueue<>(3);
        int accepted = 0;
        for (int i = 0; i < 10; i++) if (queue.offer(i)) accepted++;

        assertThat(accepted).isEqualTo(3);
        assertThat(queue.size()).isEqualTo(3);                 // memory stays bounded
        assertThat(queue.rejectedCount()).isEqualTo(7);        // and the producer was told, 7 times
    }

    @Test
    void consumingFreesCapacityAndPreservesOrder() {
        BackpressureQueue<String> queue = new BackpressureQueue<>(2);
        queue.offer("a");
        queue.offer("b");
        assertThat(queue.offer("c")).isFalse();

        assertThat(queue.poll()).contains("a");
        assertThat(queue.offer("c")).isTrue();
        assertThat(queue.poll()).contains("b");
        assertThat(queue.poll()).contains("c");
        assertThat(queue.poll()).isEmpty();
    }
}
