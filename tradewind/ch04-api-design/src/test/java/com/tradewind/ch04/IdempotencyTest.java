package com.tradewind.ch04;

import com.tradewind.ch04.Fixtures.Env;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import static com.tradewind.ch04.Fixtures.buy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IdempotencyTest {

    private final Env env = new Env();

    @Test
    void retryWithSameKeyAndBodyReturnsTheOriginalOrderAndExecutesNothingTwice() {
        var first = env.service.place("alice", "key-1", buy("BTC/EUR", 2, "60000"));
        var retry = env.service.place("alice", "key-1", buy("BTC/EUR", 2, "60000"));

        assertThat(first.replayed()).isFalse();
        assertThat(retry.replayed()).isTrue();
        assertThat(retry.order()).isEqualTo(first.order());
        assertThat(env.repository.count()).isEqualTo(1);
        assertThat(env.events).hasSize(1); // the side effect (event) also happened once
    }

    @Test
    void sameKeyWithDifferentBodyIsRejectedNotSilentlyReplayed() {
        env.service.place("alice", "key-1", buy("BTC/EUR", 2, "60000"));

        assertThatThrownBy(() -> env.service.place("alice", "key-1", buy("BTC/EUR", 3, "60000")))
                .isInstanceOf(OrderService.IdempotencyConflictException.class);
        assertThat(env.repository.count()).isEqualTo(1);
    }

    @Test
    void numericallyEqualPricesWithDifferentScaleAreTheSameRequest() {
        env.service.place("alice", "key-1", buy("BTC/EUR", 1, "10.0"));
        var retry = env.service.place("alice", "key-1", buy("BTC/EUR", 1, "10.00"));
        assertThat(retry.replayed()).isTrue();
    }

    @Test
    void keysAreScopedPerUserSoOneUserCannotReplayAnothersOrder() {
        var alices = env.service.place("alice", "shared-key", buy("BTC/EUR", 1, "100"));
        var bobs = env.service.place("bob", "shared-key", buy("ETH/EUR", 5, "200"));

        assertThat(bobs.replayed()).isFalse();
        assertThat(bobs.order().id()).isNotEqualTo(alices.order().id());
        assertThat(bobs.order().ownerId()).isEqualTo("bob");
    }

    @Test
    void keyExpiresAfterTtlSoTheStoreDoesNotGrowForever() {
        var first = env.service.place("alice", "key-1", buy("BTC/EUR", 1, "100"));
        env.clock.advanceSeconds(OrderService.IDEMPOTENCY_TTL.getSeconds() + 1);
        var second = env.service.place("alice", "key-1", buy("BTC/EUR", 9, "100")); // different body is OK now

        assertThat(second.replayed()).isFalse();
        assertThat(second.order().id()).isNotEqualTo(first.order().id());
    }

    @Test
    void concurrentDuplicateRequestsCreateExactlyOneOrder() throws Exception {
        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<OrderService.Placed>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await(); // release everyone together to maximise the race window (no sleeps)
                return env.service.place("alice", "double-click", buy("BTC/EUR", 1, "100"));
            }));
        }
        ready.await();
        go.countDown();

        List<OrderService.Placed> results = new ArrayList<>();
        for (var f : futures) results.add(f.get(5, TimeUnit.SECONDS));
        pool.shutdownNow();

        assertThat(env.repository.count()).isEqualTo(1);
        assertThat(results).filteredOn(r -> !r.replayed()).hasSize(1);
        assertThat(results).extracting(r -> r.order().id()).containsOnly(results.get(0).order().id());
    }
}
