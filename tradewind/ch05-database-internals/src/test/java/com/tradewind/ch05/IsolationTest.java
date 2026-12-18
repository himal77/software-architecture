package com.tradewind.ch05;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * MVCC snapshots and isolation levels. Interleavings are driven step by step on two connections from ONE thread,
 * which makes the "race" perfectly deterministic: no sleeps, no luck.
 */
class IsolationTest extends PostgresTest {

    private WalletRepository wallets;
    private OnCallRoster roster;

    @BeforeEach
    void seed() {
        wallets = new WalletRepository(db);
        wallets.createSystemWallet("EUR");
        wallets.createWallet(1, "alice", "EUR");
        wallets.deposit(1, bd("100"));
        roster = new OnCallRoster(db);
        roster.seed("alice", "bob");
    }

    private Connection begin(int isolation) throws SQLException {
        Connection c = db.open();
        c.setAutoCommit(false);
        c.setTransactionIsolation(isolation);
        return c;
    }

    private java.math.BigDecimal balanceIn(Connection c) throws SQLException {
        try (var st = c.createStatement(); var rs = st.executeQuery("SELECT balance FROM wallet WHERE id = 1")) {
            rs.next();
            return rs.getBigDecimal(1);
        }
    }

    @Test
    void readCommittedGivesEachStatementANewSnapshotSoTwoReadsCanDiffer() throws Exception {
        try (Connection reader = begin(Connection.TRANSACTION_READ_COMMITTED)) {
            assertThat(balanceIn(reader)).isEqualByComparingTo("100");
            wallets.creditAtomically(1, bd("50")); // another transaction commits in between

            assertThat(balanceIn(reader)).isEqualByComparingTo("150"); // non-repeatable read: legal here
            reader.commit();
        }
    }

    @Test
    void repeatableReadKeepsOneSnapshotForTheWholeTransactionAndNeverBlocksOnWriters() throws Exception {
        try (Connection reader = begin(Connection.TRANSACTION_REPEATABLE_READ)) {
            assertThat(balanceIn(reader)).isEqualByComparingTo("100");
            wallets.creditAtomically(1, bd("50")); // MVCC: the writer is not blocked by the open reader

            assertThat(balanceIn(reader)).isEqualByComparingTo("100"); // old row version still visible to this snapshot
            reader.commit();
            assertThat(wallets.find(1).balance()).isEqualByComparingTo("150");
        }
    }

    @Test
    void repeatableReadAbortsTheLaterWriterOfTheSameRowFirstUpdaterWins() throws Exception {
        try (Connection t1 = begin(Connection.TRANSACTION_REPEATABLE_READ)) {
            balanceIn(t1); // snapshot taken
            wallets.creditAtomically(1, bd("50")); // someone else commits a change to the same row

            assertThatThrownBy(() -> {
                try (var st = t1.createStatement()) {
                    st.executeUpdate("UPDATE wallet SET balance = balance + 1 WHERE id = 1");
                }
            }).isInstanceOf(SQLException.class).extracting(e -> ((SQLException) e).getSQLState())
                    .isEqualTo(DbException.SERIALIZATION_FAILURE);
            t1.rollback();
        }
    }

    /** Both doctors check "2 on call", then each takes a different row off call. Returns when both have committed. */
    private void interleavedGoOffCall(int isolation, Connection t1, Connection t2, boolean[] t2Failed) throws SQLException {
        assertThat(roster.onCallCount(t1)).isEqualTo(2);
        assertThat(roster.onCallCount(t2)).isEqualTo(2); // both read the same set BEFORE either writes
        try (var st = t1.createStatement()) {
            st.executeUpdate("UPDATE doctor_oncall SET on_call = false WHERE name = 'alice'");
        }
        t1.commit();
        try (var st = t2.createStatement()) {
            st.executeUpdate("UPDATE doctor_oncall SET on_call = false WHERE name = 'bob'");
            t2.commit();
        } catch (SQLException e) {
            assertThat(e.getSQLState()).isEqualTo(DbException.SERIALIZATION_FAILURE);
            t2Failed[0] = true;
            t2.rollback();
        }
    }

    @Test
    void writeSkewHappensUnderRepeatableReadAndLeavesNobodyOnCall() throws Exception {
        boolean[] failed = {false};
        try (Connection t1 = begin(Connection.TRANSACTION_REPEATABLE_READ);
             Connection t2 = begin(Connection.TRANSACTION_REPEATABLE_READ)) {
            interleavedGoOffCall(Connection.TRANSACTION_REPEATABLE_READ, t1, t2, failed);
        }

        // Different rows were written, so no row-level conflict existed: both commits succeeded.
        assertThat(failed[0]).isFalse();
        assertThat(roster.onCallCount()).isZero(); // invariant "at least one on call" is violated
    }

    @Test
    void serializableRejectsOneOfTheTwoTransactionsWithSqlState40001() throws Exception {
        boolean[] failed = {false};
        try (Connection t1 = begin(Connection.TRANSACTION_SERIALIZABLE);
             Connection t2 = begin(Connection.TRANSACTION_SERIALIZABLE)) {
            interleavedGoOffCall(Connection.TRANSACTION_SERIALIZABLE, t1, t2, failed);
        }

        assertThat(failed[0]).isTrue();
        assertThat(roster.onCallCount()).isEqualTo(1); // invariant preserved
    }

    @Test
    void retryingTheAbortedSerializableTransactionSeesTheNewStateAndRefuses() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        Tx tx = new Tx(db);

        // Attempt 1 loses (we force the interleaving by committing the competitor from inside the body).
        boolean wentOffCall = tx.runSerializable(3, c -> {
            boolean allowed = roster.goOffCall(c, "bob");      // reads count = 2 on attempt 1
            if (attempts.incrementAndGet() == 1) {
                new Tx(db).run(Connection.TRANSACTION_SERIALIZABLE, other -> roster.goOffCall(other, "alice")); // competitor commits first
            }
            return allowed;
        });

        // On the retry the count is 1, so the business rule now (correctly) says no.
        assertThat(attempts.get()).isEqualTo(2);
        assertThat(wentOffCall).isFalse();
        assertThat(roster.onCallCount()).isEqualTo(1);
    }
}
