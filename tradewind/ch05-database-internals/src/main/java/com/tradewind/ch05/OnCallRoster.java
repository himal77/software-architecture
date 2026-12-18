package com.tradewind.ch05;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * The write-skew example from Day 23. Invariant: at least one doctor stays on call. The rule spans MANY rows
 * (a COUNT), so no single-row CHECK can enforce it; two transactions can each read "2 on call", each update a
 * DIFFERENT row, and both pass every row-level conflict check. The same shape appears in the ledger
 * (two withdrawals each validated against a stale SUM).
 */
public class OnCallRoster {

    private final Db db;

    public OnCallRoster(Db db) {
        this.db = db;
    }

    public void seed(String... names) {
        new Tx(db).run(c -> {
            for (String n : names) {
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO doctor_oncall VALUES (?, true)")) {
                    ps.setString(1, n);
                    ps.executeUpdate();
                }
            }
            return null;
        });
    }

    /** Read the set, decide, write elsewhere: the three steps that make write skew possible. */
    public boolean goOffCall(Connection c, String name) throws SQLException {
        if (onCallCount(c) < 2) return false; // would leave nobody on call
        try (PreparedStatement ps = c.prepareStatement("UPDATE doctor_oncall SET on_call = false WHERE name = ?")) {
            ps.setString(1, name);
            ps.executeUpdate();
        }
        return true;
    }

    public int onCallCount(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM doctor_oncall WHERE on_call");
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getInt(1);
        }
    }

    public int onCallCount() {
        return new Tx(db).run(this::onCallCount);
    }
}
