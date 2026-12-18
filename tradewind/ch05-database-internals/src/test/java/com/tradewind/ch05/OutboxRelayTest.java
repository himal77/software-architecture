package com.tradewind.ch05;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OutboxRelayTest extends PostgresTest {

    private OutboxRelay relay;

    @BeforeEach
    void seed() throws SQLException {
        relay = new OutboxRelay(db);
        exec("INSERT INTO outbox (aggregate_id, event_type, payload) "
                + "SELECT 'agg-' || g, 'TransferCompleted', '{}'::jsonb FROM generate_series(1, 20) g");
    }

    private Connection begin() throws SQLException {
        Connection c = db.open();
        c.setAutoCommit(false);
        return c;
    }

    private Set<Long> ids(List<OutboxMessage> batch) {
        return batch.stream().map(OutboxMessage::id).collect(Collectors.toSet());
    }

    @Test
    void twoWorkersClaimDisjointBatchesWithoutBlockingEachOther() throws Exception {
        try (Connection a = begin(); Connection b = begin()) {
            List<OutboxMessage> batchA = relay.claim(a, 5);
            List<OutboxMessage> batchB = relay.claim(b, 5); // returns immediately although A still holds its locks

            assertThat(batchA).hasSize(5);
            assertThat(batchB).hasSize(5);
            assertThat(ids(batchA)).doesNotContainAnyElementsOf(ids(batchB));
            a.commit();
            b.commit();
        }
    }

    @Test
    void plainForUpdateMakesTheSecondWorkerWaitInsteadOfSkipping() throws Exception {
        try (Connection a = begin(); Connection b = begin()) {
            relay.claim(a, 5); // A holds the first 5 rows
            try (var st = b.createStatement()) {
                st.execute("SET lock_timeout = '100ms'"); // do not wait forever: that IS the problem being shown
            }
            assertThatThrownBy(() -> {
                try (PreparedStatement ps = b.prepareStatement(
                        "SELECT id FROM outbox WHERE status = 'PENDING' ORDER BY id LIMIT 5 FOR UPDATE")) {
                    ps.executeQuery();
                }
            }).isInstanceOf(SQLException.class)
                    .extracting(e -> ((SQLException) e).getSQLState()).isEqualTo(DbException.LOCK_NOT_AVAILABLE);
            b.rollback();
            a.rollback();
        }
    }

    @Test
    void aWorkerThatCrashesBeforeCommitReleasesItsRowsForOthers() throws Exception {
        List<OutboxMessage> lost;
        try (Connection crashing = begin()) {
            lost = relay.claim(crashing, 5);
            crashing.rollback(); // what the database does when the worker's connection dies
        }
        try (Connection healthy = begin()) {
            assertThat(ids(relay.claim(healthy, 5))).isEqualTo(ids(lost)); // same rows, no lease table, no manual reset
            healthy.rollback();
        }
        assertThat(relay.pendingCount()).isEqualTo(20);
    }

    @Test
    void publisherFailureRollsBackSoNothingIsMarkedSentButNotPublished() {
        assertThatThrownBy(() -> relay.runOnce(5, m -> {
            throw new IllegalStateException("broker down");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(relay.pendingCount()).isEqualTo(20);
    }

    @Test
    void fourConcurrentRelaysPublishEveryMessageExactlyOnce() throws Exception {
        Map<Long, Integer> publishedCount = new ConcurrentHashMap<>();
        List<Callable<Integer>> workers = new ArrayList<>();
        for (int w = 0; w < 4; w++) {
            workers.add(() -> {
                int mine = 0;
                // SKIP LOCKED gives an incomplete view: a worker may see 0 rows while others hold the rest,
                // so "got nothing" is not "done". Loop until the table itself says nothing is pending.
                while (relay.pendingCount() > 0) {
                    mine += relay.runOnce(3, m -> publishedCount.merge(m.id(), 1, Integer::sum));
                }
                return mine;
            });
        }

        List<Integer> perWorker = Concurrent.runTogether(workers);

        assertThat(perWorker.stream().mapToInt(Integer::intValue).sum()).isEqualTo(20);
        assertThat(publishedCount).hasSize(20).allSatisfy((id, n) -> assertThat(n).isEqualTo(1));
        assertThat(relay.pendingCount()).isZero();
        assertThat(new HashSet<>(publishedCount.keySet())).hasSize(20);
    }

    @Test
    void advisoryLockLetsExactlyOneWorkerRunASingletonTaskAndReleasesAtTransactionEnd() throws Exception {
        try (Connection a = begin(); Connection b = begin()) {
            assertThat(tryAdvisory(a)).isTrue();   // A wins the (non-row) lock
            assertThat(tryAdvisory(b)).isFalse();  // B does not wait: it just skips the task this round

            a.commit();                            // _xact_ variant: released automatically, no pool trap
            assertThat(tryAdvisory(b)).isTrue();
            b.commit();
        }
    }

    private boolean tryAdvisory(Connection c) throws SQLException {
        try (var st = c.createStatement(); var rs = st.executeQuery("SELECT pg_try_advisory_xact_lock(1001)")) {
            rs.next();
            return rs.getBoolean(1);
        }
    }
}
