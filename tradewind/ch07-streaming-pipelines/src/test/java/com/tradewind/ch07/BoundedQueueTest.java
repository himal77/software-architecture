package com.tradewind.ch07;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

class BoundedQueueTest {

    @Test
    void offerRejectsWhenFull() {
        var q = new BoundedQueue<Integer>(2);
        assertThat(q.offer(1)).isTrue();
        assertThat(q.offer(2)).isTrue();
        assertThat(q.offer(3)).as("full: caller must shed load").isFalse();
        assertThat(q.rejectedCount()).isEqualTo(1);
        assertThat(q.size()).isEqualTo(2);
    }

    @Test
    void offerWithTimeoutGivesUpWhenNoSpaceAppears() throws Exception {
        var q = new BoundedQueue<Integer>(1);
        q.offer(1);
        assertThat(q.offer(2, Duration.ofMillis(20))).isFalse();
    }

    @Test
    void spaceFreedByConsumerLetsProducerThrough() {
        var q = new BoundedQueue<Integer>(1);
        q.offer(1);
        q.poll();
        assertThat(q.offer(2)).isTrue();
    }

    @Test
    void putBlocksProducerUntilConsumerMakesRoom() throws Exception {
        var q = new BoundedQueue<Integer>(1);
        q.put(1);
        var done = new AtomicBoolean();
        Thread producer = new Thread(() -> {
            try {
                q.put(2); // must block: the queue is full
                done.set(true);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        producer.start();

        // Wait (bounded) until the producer is parked inside put(): observable state, no fixed sleep.
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (producer.getState() != Thread.State.WAITING && System.nanoTime() < deadline) Thread.onSpinWait();
        assertThat(producer.getState()).isEqualTo(Thread.State.WAITING);
        assertThat(done).isFalse();

        assertThat(q.take()).isEqualTo(1); // consumer frees a slot
        producer.join(5_000);
        assertThat(done).isTrue();
        assertThat(q.poll()).contains(2);
    }
}
