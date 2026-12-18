package com.tradewind.ch05;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Reads the planner's mind with EXPLAIN. Data volumes are chosen so the choice is not a coin flip:
 * 20,000 SENT rows and only 50 PENDING rows, like a real outbox.
 */
class IndexPlanTest extends PostgresTest {

    @BeforeEach
    void seed() throws SQLException {
        exec("INSERT INTO outbox (aggregate_id, event_type, payload, status) "
                + "SELECT 'a' || g, 'T', '{}'::jsonb, CASE WHEN g > 20000 THEN 'PENDING' ELSE 'SENT' END "
                + "FROM generate_series(1, 20050) g");
        exec("INSERT INTO wallet (id, owner, currency) SELECT g, 'u' || g, 'EUR' FROM generate_series(1, 100) g");
        exec("INSERT INTO ledger_entry (transfer_id, wallet_id, amount, created_at) "
                + "SELECT gen_random_uuid(), 1 + (g % 100), 1, now() - (g || ' seconds')::interval "
                + "FROM generate_series(1, 30000) g");
        exec("ANALYZE outbox");
        exec("ANALYZE ledger_entry");
    }

    @Test
    void partialIndexIsUsedWhenTheQueryRepeatsTheIndexPredicate() throws Exception {
        String plan = explain("SELECT * FROM outbox WHERE status = 'PENDING' ORDER BY id LIMIT 10");

        assertThat(plan).contains("outbox_pending_idx");
        assertThat(queryLong("SELECT pg_relation_size('outbox_pending_idx')"))
                .as("index only contains PENDING rows, so it is a fraction of the table index")
                .isLessThan(queryLong("SELECT pg_relation_size('outbox_pkey')") / 10);
    }

    @Test
    void partialIndexIsNotUsedForARowsetItDoesNotContain() throws Exception {
        String plan = explain("SELECT * FROM outbox WHERE status = 'SENT' ORDER BY id LIMIT 10");

        assertThat(plan).doesNotContain("outbox_pending_idx"); // SENT rows are not in that index at all
    }

    @Test
    void parameterisedQueryWithAGenericPlanCannotUseThePartialIndex() throws Exception {
        // The planner may only use a partial index if it can PROVE the query implies the index predicate.
        // With a bind parameter and a generic (reused) plan the value is unknown at plan time, so it cannot.
        // Postgres switches prepared statements to generic plans after a few executions: the classic surprise
        // when a query is fast in psql and slow in the application. Fix: write the literal in the SQL.
        try (Connection c = db.open(); var st = c.createStatement()) {
            st.execute("SET plan_cache_mode = force_generic_plan");
            st.execute("PREPARE pending_q (text) AS SELECT * FROM outbox WHERE status = $1 ORDER BY id LIMIT 10");
            StringBuilder plan = new StringBuilder();
            try (var rs = st.executeQuery("EXPLAIN EXECUTE pending_q('PENDING')")) {
                while (rs.next()) plan.append(rs.getString(1)).append('\n');
            }
            assertThat(plan.toString()).doesNotContain("outbox_pending_idx");
        }
    }

    @Test
    void compositeIndexServesEqualityThenSortButNotAQueryThatSkipsItsLeadingColumn() throws Exception {
        String withPrefix = explain("SELECT * FROM ledger_entry WHERE wallet_id = 7 ORDER BY created_at DESC LIMIT 10");
        String skippedPrefix = explain("SELECT * FROM ledger_entry WHERE created_at > now() - interval '5 seconds'");

        assertThat(withPrefix).contains("ledger_entry_wallet_created_idx");
        assertThat(withPrefix).doesNotContain("Sort"); // the index order IS the requested order: no sort step
        assertThat(skippedPrefix).doesNotContain("ledger_entry_wallet_created_idx"); // left-prefix rule
    }
}
