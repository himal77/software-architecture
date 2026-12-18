package com.tradewind.ch05;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

/** Minimal, ordered SQL migration runner (Flyway/Liquibase do this plus checksums and history in production). */
public final class Migrations {

    private static final List<String> SCRIPTS = List.of("db/V1__ledger.sql", "db/V2__on_call_roster.sql");

    private Migrations() {
    }

    public static void apply(Connection c) throws SQLException {
        for (String script : SCRIPTS) {
            try (InputStream in = Migrations.class.getClassLoader().getResourceAsStream(script);
                 Statement st = c.createStatement()) {
                if (in == null) throw new IllegalStateException("missing migration " + script);
                st.execute(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
