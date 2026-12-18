package com.tradewind.ch02;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IdempotencyStoreTest {

    /** A clock the test moves by hand, so TTL tests never sleep. */
    static class MutableClock extends Clock {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(java.time.ZoneId z) { return this; }
        public Instant instant() { return now; }
        void advance(Duration d) { now = now.plus(d); }
    }

    private final MutableClock clock = new MutableClock();
    private final IdempotencyStore store = new IdempotencyStore(clock, Duration.ofHours(24));

    @Test
    void retriedRequestExecutesOnceAndReturnsTheStoredResult() {
        AtomicInteger executions = new AtomicInteger();

        String first = store.execute("k1", "BUY 1 BTC", () -> "result-" + executions.incrementAndGet());
        String retry = store.execute("k1", "BUY 1 BTC", () -> "result-" + executions.incrementAndGet());

        assertThat(executions.get()).isEqualTo(1);
        assertThat(retry).isEqualTo(first);
    }

    @Test
    void sameKeyWithDifferentPayloadIsRejected() {
        store.execute("k1", "BUY 1 BTC", () -> "ok");

        assertThatThrownBy(() -> store.execute("k1", "BUY 100 BTC", () -> "ok"))
                .isInstanceOf(ConflictingIdempotencyKeyException.class);
    }

    @Test
    void failedAttemptReleasesTheKeySoTheClientCanRetry() {
        assertThatThrownBy(() -> store.execute("k1", "p", () -> { throw new IllegalStateException("db down"); }))
                .isInstanceOf(IllegalStateException.class);

        // If the failure had been cached, this retry would replay the error forever.
        assertThat(store.<String>execute("k1", "p", () -> "ok")).isEqualTo("ok");
    }

    @Test
    void entriesExpireAfterTheTtl() {
        AtomicInteger executions = new AtomicInteger();
        store.execute("k1", "p", executions::incrementAndGet);

        clock.advance(Duration.ofHours(25));
        store.execute("k1", "p", executions::incrementAndGet);

        assertThat(executions.get()).isEqualTo(2);
    }

    @Test
    void concurrentDuplicatesWaitForTheFirstAttemptInsteadOfRunningTwice() throws Exception {
        AtomicInteger executions = new AtomicInteger();
        CountDownLatch firstStarted = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<String> a = pool.submit(() -> store.execute("k1", "p", () -> {
                executions.incrementAndGet();
                firstStarted.countDown();
                await(releaseFirst);
                return "done";
            }));
            assertThat(firstStarted.await(5, TimeUnit.SECONDS)).isTrue();
            // The client "times out" and retries while the first attempt is still in flight.
            Future<String> b = pool.submit(() -> store.execute("k1", "p", () -> {
                executions.incrementAndGet();
                return "second";
            }));
            releaseFirst.countDown();

            assertThat(a.get(5, TimeUnit.SECONDS)).isEqualTo("done");
            assertThat(b.get(5, TimeUnit.SECONDS)).isEqualTo("done");
            assertThat(executions.get()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void orderSubmissionRetryCreatesOneOrderAndOneEvent() {
        OutboxStore outbox = new OutboxStore();
        OrderSubmissionService service = new OrderSubmissionService(store, outbox);
        Order order = new Order(UUID.randomUUID(), "acc-1", "BTC", Order.Side.BUY, 1,
                Money.of("60000", "EUR"), clock.instant());

        var r1 = service.submit("key-1", order);
        var r2 = service.submit("key-1", order);   // client never saw the 202, so it retries
        var r3 = service.submit("key-1", order);

        assertThat(r2).isEqualTo(r1);
        assertThat(r3).isEqualTo(r1);
        assertThat(service.storedOrders()).isEqualTo(1);
        assertThat(outbox.totalEvents()).isEqualTo(1);
    }

    private static void await(CountDownLatch l) {
        try {
            if (!l.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("latch timeout");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
