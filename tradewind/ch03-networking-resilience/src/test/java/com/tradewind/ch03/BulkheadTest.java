package com.tradewind.ch03;

import com.tradewind.ch03.Exceptions.BulkheadFullException;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BulkheadTest {

    @Test
    void rejectsTheCallBeyondMaxConcurrentAndRecoversWhenOneFinishes() throws Exception {
        Bulkhead bulkhead = new Bulkhead("notifications", 2);
        CountDownLatch bothInside = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // Latches, not sleeps: two calls are provably inside the bulkhead before the third is attempted.
            Future<String> a = pool.submit(() -> bulkhead.execute(() -> hold(bothInside, release)));
            Future<String> b = pool.submit(() -> bulkhead.execute(() -> hold(bothInside, release)));
            assertThat(bothInside.await(5, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> bulkhead.execute(() -> "third")).isInstanceOf(BulkheadFullException.class);

            release.countDown();
            a.get(5, TimeUnit.SECONDS);
            b.get(5, TimeUnit.SECONDS);

            assertThat(bulkhead.execute(() -> "after")).isEqualTo("after");
            assertThat(bulkhead.availablePermits()).isEqualTo(2);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void permitIsReleasedEvenWhenTheOperationThrows() {
        Bulkhead bulkhead = new Bulkhead("wallet", 1);
        assertThatThrownBy(() -> bulkhead.execute(() -> { throw new IllegalStateException("boom"); }))
                .isInstanceOf(IllegalStateException.class);

        assertThat(bulkhead.execute(() -> "still usable")).isEqualTo("still usable");
    }

    @Test
    void aSlowDependencyOnlyExhaustsItsOwnCompartment() {
        Bulkhead slow = new Bulkhead("notifications", 1);
        Bulkhead healthy = new Bulkhead("wallet", 1);

        slow.execute(() -> {
            // notifications is hung and holds its only permit; wallet traffic is unaffected
            assertThatThrownBy(() -> slow.execute(() -> "x")).isInstanceOf(BulkheadFullException.class);
            assertThat(healthy.execute(() -> "wallet ok")).isEqualTo("wallet ok");
            return null;
        });
    }

    private static String hold(CountDownLatch inside, CountDownLatch release) {
        inside.countDown();
        try {
            if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("never released");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return "done";
    }
}
