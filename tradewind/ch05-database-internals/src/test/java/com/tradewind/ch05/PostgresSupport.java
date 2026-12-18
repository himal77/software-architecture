package com.tradewind.ch05;

import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Supplies a REAL PostgreSQL 16 (SKIP LOCKED, isolation levels and EXPLAIN cannot be faked by H2).
 *
 * <ol>
 *   <li>If env {@code TRADEWIND_PG_URL} is set (e.g. {@code jdbc:postgresql://localhost:5432/tradewind}), that
 *       server is used (user/password from {@code TRADEWIND_PG_USER} / {@code TRADEWIND_PG_PASSWORD},
 *       default postgres/test). WARNING: the {@code public} schema of that database is DROPPED before each test.</li>
 *   <li>Otherwise Testcontainers starts {@code postgres:16-alpine} if Docker is reachable.</li>
 *   <li>Otherwise {@link #available()} is false and every test class is skipped, not failed.</li>
 * </ol>
 */
final class PostgresSupport {

    private static boolean initialised;
    private static Db db;

    private PostgresSupport() {
    }

    static synchronized boolean available() {
        if (!initialised) {
            initialised = true;
            db = init();
        }
        return db != null;
    }

    static Db db() {
        if (!available()) throw new IllegalStateException("no PostgreSQL available");
        return db;
    }

    private static Db init() {
        String url = System.getenv("TRADEWIND_PG_URL");
        if (url != null && !url.isBlank()) {
            String user = System.getenv().getOrDefault("TRADEWIND_PG_USER", "postgres");
            String pw = System.getenv().getOrDefault("TRADEWIND_PG_PASSWORD", "test");
            return () -> DriverManager.getConnection(url, user, pw);
        }
        try {
            if (!DockerClientFactory.instance().isDockerAvailable()) return null;
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
        PostgreSQLContainer<?> pg = new PostgreSQLContainer<>("postgres:16-alpine");
        pg.start();
        Runtime.getRuntime().addShutdownHook(new Thread(pg::stop));
        return () -> DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
    }

    /** Fresh schema for every test: tests must not depend on each other's rows. */
    static void resetSchema() throws SQLException {
        try (Connection c = db().open(); Statement st = c.createStatement()) {
            st.execute("DROP SCHEMA public CASCADE");
            st.execute("CREATE SCHEMA public");
            Migrations.apply(c);
        }
    }
}
