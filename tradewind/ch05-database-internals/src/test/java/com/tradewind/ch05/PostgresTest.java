package com.tradewind.ch05;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Base class: skips the whole class when no Postgres is reachable, otherwise resets the schema per test. */
abstract class PostgresTest {

    protected Db db;

    @BeforeAll
    static void requirePostgres() {
        Assumptions.assumeTrue(PostgresSupport.available(),
                "No PostgreSQL: start Docker (Testcontainers) or set TRADEWIND_PG_URL. Tests skipped.");
    }

    @BeforeEach
    void freshSchema() throws SQLException {
        PostgresSupport.resetSchema();
        db = PostgresSupport.db();
    }

    protected static BigDecimal bd(String s) {
        return new BigDecimal(s);
    }

    protected long queryLong(String sql) throws SQLException {
        try (Connection c = db.open(); PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }

    protected BigDecimal queryDecimal(String sql) throws SQLException {
        try (Connection c = db.open(); PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getBigDecimal(1);
        }
    }

    protected void exec(String sql) throws SQLException {
        try (Connection c = db.open(); var st = c.createStatement()) {
            st.execute(sql);
        }
    }

    /** EXPLAIN output as one string, so tests can assert on node and index names. */
    protected String explain(String sql) throws SQLException {
        List<String> lines = new ArrayList<>();
        try (Connection c = db.open(); var st = c.createStatement(); ResultSet rs = st.executeQuery("EXPLAIN " + sql)) {
            while (rs.next()) lines.add(rs.getString(1));
        }
        return String.join("\n", lines);
    }
}
