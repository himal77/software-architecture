package com.tradewind.ch02;

import com.tradewind.ch02.VectorClock.Ordering;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ClocksTest {

    @Test
    void lamportReceiveIsOrderedAfterSend() {
        LamportClock a = new LamportClock();
        LamportClock b = new LamportClock();
        for (int i = 0; i < 10; i++) b.tick();       // B is "busier" than A

        long sendStamp = a.tick();                   // A sends with stamp 1
        long receiveStamp = b.receive(sendStamp);

        assertThat(receiveStamp).isGreaterThan(sendStamp);
    }

    @Test
    void lamportJumpsAheadWhenTheSenderIsAheadOfTheReceiver() {
        LamportClock a = new LamportClock();
        LamportClock b = new LamportClock();
        for (int i = 0; i < 50; i++) a.tick();

        assertThat(b.receive(a.time())).isEqualTo(51);
    }

    @Test
    void lamportCannotTellConcurrentFromOrdered() {
        // Two unrelated events on different nodes get different numbers, which "looks" ordered.
        LamportClock a = new LamportClock();
        LamportClock b = new LamportClock();
        b.tick();
        b.tick();
        assertThat(a.tick()).isLessThan(b.time());   // yet neither caused the other: information is lost
    }

    @Test
    void causalChainIsBeforeAfter() {
        VectorClock a1 = new VectorClock().increment("A");
        VectorClock b1 = a1.merge(a1, "B");            // B receives A's message, then ticks

        assertThat(a1.compare(b1)).isEqualTo(Ordering.BEFORE);
        assertThat(b1.compare(a1)).isEqualTo(Ordering.AFTER);
    }

    @Test
    void independentWritesAreDetectedAsConcurrent() {
        // Both replicas start from the same cart version, then each accepts a write while partitioned.
        VectorClock base = new VectorClock().increment("A");
        VectorClock onA = base.increment("A");         // user adds BTC on replica A
        VectorClock onB = base.increment("B");         // user adds ETH on replica B

        assertThat(onA.compare(onB)).isEqualTo(Ordering.CONCURRENT);
        assertThat(onB.compare(onA)).isEqualTo(Ordering.CONCURRENT);
    }

    @Test
    void mergingResolvesTheConflictAndDominatesBothSides() {
        VectorClock base = new VectorClock().increment("A");
        VectorClock onA = base.increment("A");
        VectorClock onB = base.increment("B");

        VectorClock resolved = onA.merge(onB, "A");

        assertThat(resolved.compare(onA)).isEqualTo(Ordering.AFTER);
        assertThat(resolved.compare(onB)).isEqualTo(Ordering.AFTER);
    }

    @Test
    void equalClocksAreEqualAndClocksAreImmutable() {
        VectorClock c = new VectorClock().increment("A");
        VectorClock same = new VectorClock().increment("A");
        c.increment("A");                              // result discarded: c must not change

        assertThat(c.compare(same)).isEqualTo(Ordering.EQUAL);
        assertThat(c.get("A")).isEqualTo(1);
    }

    @Test
    void lastWriteWinsOnWallClockSilentlyDropsAConcurrentWrite() {
        // Wall-clock LWW: pick the larger timestamp. Replica B's clock runs 300 ms fast.
        long writeOnA = 1_000;
        long writeOnBTimestamp = 700 + 300;            // B actually wrote EARLIER (700) but looks later
        String winner = writeOnBTimestamp >= writeOnA ? "B" : "A";
        assertThat(winner).isEqualTo("B");             // A's write vanishes with no signal to anybody

        // The vector clock refuses to pick: it surfaces the conflict so the application can merge.
        VectorClock base = new VectorClock().increment("A");
        assertThat(base.increment("A").compare(base.increment("B"))).isEqualTo(Ordering.CONCURRENT);
    }

    @Test
    void quorumOverlapRuleAndMajorities() {
        assertThat(new Quorum(3, 2, 2).readsSeeLatestWrite()).isTrue();    // R + W > N
        assertThat(new Quorum(3, 1, 1).readsSeeLatestWrite()).isFalse();   // fast, but stale reads possible
        assertThat(new Quorum(3, 3, 1).writeFailuresTolerated()).isZero(); // W = N: one dead node blocks writes

        assertThat(Quorum.crashesTolerated(3)).isEqualTo(1);
        assertThat(Quorum.crashesTolerated(4)).isEqualTo(1);               // 4 nodes tolerate no more than 3
        assertThat(Quorum.crashesTolerated(5)).isEqualTo(2);
    }
}
