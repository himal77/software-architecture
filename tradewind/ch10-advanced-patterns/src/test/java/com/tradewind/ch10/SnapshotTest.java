package com.tradewind.ch10;

import static com.tradewind.ch10.Fixture.bd;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class SnapshotTest {

    private Fixture populated(int every, int deposits) {
        var f = new Fixture(every);
        f.service.open("w1", "EUR");
        for (int i = 1; i <= deposits; i++) {
            f.service.deposit("w1", bd(String.valueOf(i)), "BANK");
        }
        return f;
    }

    @Test
    void snapshotPlusTailEqualsFullReplay() {
        var f = populated(10, 25); // 26 events, snapshots at 10 and 20

        var viaSnapshot = f.repo.load("w1");
        var fullReplay = Wallet.replay(Wallet.empty("w1"), f.store.read("w1", 0));

        assertThat(f.repo.hasSnapshot("w1")).isTrue();
        assertThat(viaSnapshot).isEqualTo(fullReplay);
    }

    @Test
    void loadingOnlyReadsTheTailAfterTheSnapshot() {
        var f = populated(10, 25);

        f.repo.load("w1");

        assertThat(f.repo.lastTailSize()).isEqualTo(6); // events 21..26, not all 26
    }

    @Test
    void droppingSnapshotsChangesSpeedNotState() {
        var f = populated(10, 25);
        var withSnapshot = f.repo.load("w1");

        f.repo.dropSnapshots();
        var withoutSnapshot = f.repo.load("w1");

        assertThat(withoutSnapshot).isEqualTo(withSnapshot);
        assertThat(f.repo.lastTailSize()).isEqualTo(26);
    }

    @Test
    void policyDetectsABoundaryJumpedOverByAMultiEventAppend() {
        var policy = new SnapshotPolicy(10);
        assertThat(policy.shouldSnapshot(8, 9)).isFalse();
        assertThat(policy.shouldSnapshot(9, 10)).isTrue();
        assertThat(policy.shouldSnapshot(9, 12)).isTrue(); // jumped over 10
        assertThat(policy.shouldSnapshot(10, 19)).isFalse();
    }

    @Test
    void policyRejectsNonPositiveInterval() {
        assertThatThrownBy(() -> new SnapshotPolicy(0)).isInstanceOf(IllegalArgumentException.class);
    }
}
