package com.tradewind.ch11;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class LeaderElectionAndFencingTest {

    private static final Duration TTL = Duration.ofSeconds(10);

    private final MutableClock clock = new MutableClock();
    private final LeaseStore store = new LeaseStore(clock);
    private final LeaseLeaderElection a = new LeaseLeaderElection(store, "order-matcher", "A", TTL);
    private final LeaseLeaderElection b = new LeaseLeaderElection(store, "order-matcher", "B", TTL);

    @Test
    void onlyOneNodeLeadsAtATime() {
        a.campaign();
        b.campaign();

        assertThat(a.isLeader()).isTrue();
        assertThat(b.isLeader()).isFalse();
        assertThat(List.of(a, b).stream().filter(LeaseLeaderElection::isLeader)).hasSize(1);
    }

    @Test
    void leaderKeepsLeadershipAndTokenByRenewing() {
        a.campaign();
        long first = a.fencingToken();

        clock.advance(Duration.ofSeconds(6));
        a.campaign(); // renew before expiry
        clock.advance(Duration.ofSeconds(6));
        b.campaign(); // would have won if A had not renewed

        assertThat(a.isLeader()).isTrue();
        assertThat(b.isLeader()).isFalse();
        assertThat(a.fencingToken()).isEqualTo(first);
    }

    @Test
    void anotherNodeTakesOverAfterExpiryWithAHigherToken() {
        a.campaign();
        long tokenA = a.fencingToken();

        clock.advance(Duration.ofSeconds(11)); // A stops renewing (crashed or paused)
        b.campaign();

        assertThat(b.isLeader()).isTrue();
        assertThat(b.fencingToken()).isGreaterThan(tokenA);
        assertThat(a.isLeader()).isFalse();
    }

    @Test
    void aLeaderThatLetItsLeaseLapseGetsANewTokenEvenIfNobodyElseTookOver() {
        a.campaign();
        long first = a.fencingToken();
        clock.advance(Duration.ofSeconds(11));

        a.campaign();

        assertThat(a.fencingToken()).isGreaterThan(first);
    }

    @Test
    void fencingTokenBlocksTheStaleLeaderAfterAPause() {
        var ledger = new FencedResource<String>();

        a.campaign();
        ledger.write(a.fencingToken(), "A: write 1"); // A leads normally

        clock.advance(Duration.ofSeconds(30));       // A is frozen (long GC pause); lease expires
        b.campaign();
        ledger.write(b.fencingToken(), "B: write 2"); // B is the legitimate leader now

        // A wakes up. Its local state still says "I lead", which is the whole danger.
        assertThat(a.believesLeader()).isTrue();
        assertThat(a.isLeader()).isFalse();
        assertThatThrownBy(() -> ledger.write(a.fencingToken(), "A: stale write"))
                .isInstanceOf(FencedResource.StaleTokenException.class);

        assertThat(ledger.accepted()).containsExactly("A: write 1", "B: write 2");
        assertThat(ledger.rejectedCount()).isEqualTo(1);
    }

    @Test
    void sameTokenMayWriteRepeatedly() {
        var ledger = new FencedResource<String>();
        a.campaign();
        ledger.write(a.fencingToken(), "1");
        ledger.write(a.fencingToken(), "2");

        assertThat(ledger.accepted()).containsExactly("1", "2");
    }

    @Test
    void aNodeThatNeverLedHasNoToken() {
        assertThatThrownBy(b::fencingToken).isInstanceOf(IllegalStateException.class);
    }
}
