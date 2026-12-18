package com.tradewind.ch05;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Ledger correctness: double entry, CHECK backstops, atomic outbox write, and deadlock freedom via lock ordering. */
class LedgerTest extends PostgresTest {

    private WalletRepository wallets;

    @BeforeEach
    void seed() {
        wallets = new WalletRepository(db);
        wallets.createSystemWallet("EUR");
        wallets.createWallet(1, "alice", "EUR");
        wallets.createWallet(2, "bob", "EUR");
        wallets.deposit(1, bd("1000"));
        wallets.deposit(2, bd("1000"));
    }

    @Test
    void transferWritesBalancedDoubleEntryAndOneOutboxRowAtomically() throws Exception {
        long outboxBefore = queryLong("SELECT count(*) FROM outbox");
        var id = wallets.transfer(1, 2, bd("250"));

        assertThat(wallets.find(1).balance()).isEqualByComparingTo("750");
        assertThat(wallets.find(2).balance()).isEqualByComparingTo("1250");
        // every transfer sums to zero: money moved, none created or destroyed
        assertThat(queryDecimal("SELECT sum(amount) FROM ledger_entry WHERE transfer_id = '" + id + "'")).isEqualByComparingTo("0");
        assertThat(queryLong("SELECT count(*) FROM ledger_entry WHERE transfer_id = '" + id + "'")).isEqualTo(2);
        assertThat(queryLong("SELECT count(*) FROM outbox")).isEqualTo(outboxBefore + 1);
    }

    @Test
    void failedTransferRollsBackBalancesLedgerAndOutboxTogether() throws Exception {
        long ledgerBefore = queryLong("SELECT count(*) FROM ledger_entry");
        long outboxBefore = queryLong("SELECT count(*) FROM outbox");

        assertThatThrownBy(() -> wallets.transfer(1, 2, bd("5000"))).isInstanceOf(InsufficientFundsException.class);

        assertThat(wallets.find(1).balance()).isEqualByComparingTo("1000");
        assertThat(queryLong("SELECT count(*) FROM ledger_entry")).isEqualTo(ledgerBefore);
        assertThat(queryLong("SELECT count(*) FROM outbox")).isEqualTo(outboxBefore); // no event for a transfer that never happened
    }

    @Test
    void checkConstraintsAreTheBackstopWhenApplicationCodeIsBypassed() {
        // A buggy script or another service writing straight to the table still cannot overdraw or write a zero entry.
        assertThatThrownBy(() -> exec("UPDATE wallet SET balance = -1 WHERE id = 1"))
                .hasMessageContaining("wallet_no_overdraft")
                .extracting(e -> ((SQLException) e).getSQLState()).isEqualTo(DbException.CHECK_VIOLATION);
        assertThatThrownBy(() -> exec("INSERT INTO ledger_entry (transfer_id, wallet_id, amount) VALUES (gen_random_uuid(), 1, 0)"))
                .extracting(e -> ((SQLException) e).getSQLState()).isEqualTo(DbException.CHECK_VIOLATION);
    }

    @Test
    void oppositeTransfersWithOrderedLockingNeverDeadlock() throws Exception {
        int rounds = 100;
        Callable<Integer> aToB = () -> {
            for (int i = 0; i < rounds; i++) wallets.transfer(1, 2, bd("1"));
            return rounds;
        };
        Callable<Integer> bToA = () -> {
            for (int i = 0; i < rounds; i++) wallets.transfer(2, 1, bd("1"));
            return rounds;
        };

        // Any DbException (deadlock 40P01) would propagate out of runTogether and fail the test.
        List<Integer> done = Concurrent.runTogether(List.of(aToB, bToA));

        assertThat(done).containsExactly(rounds, rounds);
        assertThat(wallets.find(1).balance()).isEqualByComparingTo("1000");
        assertThat(wallets.find(2).balance()).isEqualByComparingTo("1000");
        assertLedgerReconciles();
    }

    @Test
    void oppositeTransfersWithUnorderedLockingDeadlockAndPostgresKillsOne() throws Exception {
        // Freeze both transactions at the fatal moment: each holds its source row and wants the other's.
        CountDownLatch bothHoldFirstLock = new CountDownLatch(2);
        Callable<String> aToB = () -> unordered(1, 2, bothHoldFirstLock);
        Callable<String> bToA = () -> unordered(2, 1, bothHoldFirstLock);

        List<String> outcomes = Concurrent.runTogether(List.of(aToB, bToA));

        assertThat(outcomes).containsExactlyInAnyOrder("committed", DbException.DEADLOCK_DETECTED);
        // The victim's rollback released its lock, the survivor committed exactly one transfer.
        assertThat(queryLong("SELECT count(*) FROM outbox WHERE event_type = 'TransferCompleted'")).isEqualTo(3); // 2 deposits + 1
        assertLedgerReconciles();
    }

    private String unordered(long from, long to, CountDownLatch bothHoldFirstLock) throws Exception {
        try (Connection c = db.open()) {
            c.setAutoCommit(false);
            // Production default is 1 s; shorten it for this session so the test is quick. Detection logic is identical.
            try (var st = c.createStatement()) {
                st.execute("SET deadlock_timeout = '50ms'");
            }
            try {
                wallets.transferUnordered(c, from, to, bd("1"), () -> {
                    bothHoldFirstLock.countDown();
                    try {
                        if (!bothHoldFirstLock.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("peer never arrived");
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
                c.commit();
                return "committed";
            } catch (SQLException e) {
                c.rollback();
                return e.getSQLState();
            }
        }
    }

    /** The reconciliation invariant: each wallet's cached balance equals the sum of its ledger entries. */
    private void assertLedgerReconciles() throws SQLException {
        assertThat(queryLong("SELECT count(*) FROM wallet w WHERE w.balance <> "
                + "(SELECT COALESCE(sum(amount), 0) FROM ledger_entry e WHERE e.wallet_id = w.id)")).isZero();
        assertThat(queryDecimal("SELECT COALESCE(sum(amount), 0) FROM ledger_entry")).isEqualByComparingTo("0");
        assertThat(queryLong("SELECT count(*) FROM (SELECT transfer_id FROM ledger_entry GROUP BY transfer_id "
                + "HAVING sum(amount) <> 0) t")).isZero();
    }
}
