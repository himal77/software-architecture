package com.tradewind.ch05;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Lost update, and the three fixes: version column, atomic SQL, (ordered row locks are in LedgerTest). */
class LockingStrategiesTest extends PostgresTest {

    private WalletRepository wallets;

    @BeforeEach
    void seed() {
        wallets = new WalletRepository(db);
        wallets.createSystemWallet("EUR");
        wallets.createWallet(1, "alice", "EUR");
        wallets.deposit(1, bd("100"));
    }

    @Test
    void readModifyWriteWithoutProtectionLosesAnUpdate() {
        Wallet seenByA = wallets.find(1); // both "requests" read 100
        Wallet seenByB = wallets.find(1);

        wallets.saveBlind(1, seenByA.balance().add(bd("10"))); // A: 100 + 10
        wallets.saveBlind(1, seenByB.balance().add(bd("20"))); // B: 100 + 20, computed from a stale read

        // Both succeeded, no error, no exception: A's +10 simply vanished. Correct answer would be 130.
        assertThat(wallets.find(1).balance()).isEqualByComparingTo("120");
    }

    @Test
    void versionColumnTurnsTheLostUpdateIntoADetectableConflict() {
        Wallet seenByA = wallets.find(1);
        Wallet seenByB = wallets.find(1);

        wallets.saveIfUnchanged(seenByA, seenByA.balance().add(bd("10")));
        assertThatThrownBy(() -> wallets.saveIfUnchanged(seenByB, seenByB.balance().add(bd("20"))))
                .isInstanceOf(OptimisticLockException.class);

        // The caller's job is to retry with FRESH data, never to force the write.
        Wallet fresh = wallets.find(1);
        wallets.saveIfUnchanged(fresh, fresh.balance().add(bd("20")));
        assertThat(wallets.find(1).balance()).isEqualByComparingTo("130");
        assertThat(wallets.find(1).version()).isEqualTo(fresh.version() + 1);
    }

    @Test
    void atomicRelativeUpdateNeedsNoReadAndLosesNothingUnderConcurrency() throws Exception {
        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            tasks.add(() -> {
                for (int i = 0; i < 10; i++) wallets.creditAtomically(1, bd("1"));
                return 10;
            });
        }
        Concurrent.runTogether(tasks);

        assertThat(wallets.find(1).balance()).isEqualByComparingTo("180"); // 100 + 8 x 10, nothing lost
    }
}
