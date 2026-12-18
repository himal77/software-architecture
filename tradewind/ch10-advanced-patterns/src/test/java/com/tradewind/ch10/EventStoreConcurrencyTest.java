package com.tradewind.ch10;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class EventStoreConcurrencyTest {

    private final EventStore store = new EventStore(EventCodec.standard());

    @Test
    void appendWithStaleExpectedVersionIsRejected() {
        store.append("w1", 0, List.of(new WalletEvent.Opened("w1", "EUR")));
        store.append("w1", 1, List.of(new WalletEvent.Deposited("w1", new java.math.BigDecimal("5"), "BANK")));

        // a second writer still believes the stream is at version 1
        assertThatThrownBy(() -> store.append("w1", 1, List.of(new WalletEvent.Withdrawn("w1", new java.math.BigDecimal("1")))))
                .isInstanceOfSatisfying(ConcurrencyException.class, e -> {
                    assertThat(e.expected()).isEqualTo(1);
                    assertThat(e.actual()).isEqualTo(2);
                });
        assertThat(store.currentVersion("w1")).isEqualTo(2);
    }

    @Test
    void appendingToANewStreamRequiresVersionZero() {
        assertThatThrownBy(() -> store.append("new", 3, List.of(new WalletEvent.Opened("new", "EUR"))))
                .isInstanceOf(ConcurrencyException.class);
    }

    @Test
    void ofTwoRacingWritersExactlyOneWins() throws Exception {
        store.append("w1", 0, List.of(new WalletEvent.Opened("w1", "EUR")));
        var start = new CountDownLatch(1);
        var wins = new AtomicInteger();
        var conflicts = new AtomicInteger();

        Runnable writer = () -> {
            try {
                start.await();
                store.append("w1", 1, List.of(new WalletEvent.Deposited("w1", new java.math.BigDecimal("1"), "BANK")));
                wins.incrementAndGet();
            } catch (ConcurrencyException e) {
                conflicts.incrementAndGet();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        var a = new Thread(writer);
        var b = new Thread(writer);
        a.start();
        b.start();
        start.countDown();
        a.join();
        b.join();

        // the outcome is deterministic even though the interleaving is not
        assertThat(wins.get()).isEqualTo(1);
        assertThat(conflicts.get()).isEqualTo(1);
        assertThat(store.currentVersion("w1")).isEqualTo(2);
    }
}
