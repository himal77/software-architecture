package com.tradewind.ch05;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The wallet ledger. Shows the three ways to keep concurrent writers from corrupting a balance:
 * pessimistic row locks taken in a global order ({@link #transfer}), optimistic version checks
 * ({@link #saveIfUnchanged}) and a single atomic UPDATE ({@link #creditAtomically}); plus CHECK constraints as the backstop.
 */
public class WalletRepository {

    public static final long SYSTEM_WALLET_ID = 0L;

    private final Db db;
    private final Tx tx;

    public WalletRepository(Db db) {
        this.db = db;
        this.tx = new Tx(db);
    }

    // ---------------------------------------------------------------- setup

    public void createWallet(long id, String owner, String currency) {
        insertWallet(id, owner, "USER", currency);
    }

    /** The counter-party of deposits. May go negative (kind = SYSTEM): it holds "money that entered the platform". */
    public void createSystemWallet(String currency) {
        insertWallet(SYSTEM_WALLET_ID, "tradewind-system", "SYSTEM", currency);
    }

    private void insertWallet(long id, String owner, String kind, String currency) {
        tx.run(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO wallet (id, owner, kind, currency) VALUES (?, ?, ?, ?)")) {
                ps.setLong(1, id);
                ps.setString(2, owner);
                ps.setString(3, kind);
                ps.setString(4, currency);
                return ps.executeUpdate();
            }
        });
    }

    public UUID deposit(long walletId, BigDecimal amount) {
        return transfer(SYSTEM_WALLET_ID, walletId, amount);
    }

    // ---------------------------------------------------------------- pessimistic: ordered locking

    /**
     * Moves money atomically: lock both rows, check funds, update both balances, write two ledger rows and one
     * outbox row, commit. Because the outbox row is in the SAME transaction, "money moved" and "event will be
     * published" can never disagree.
     *
     * <p>Both rows are locked with ONE statement ordered by id. If transfer(A to B) and transfer(B to A) each locked
     * "my source first", they would take the locks in opposite orders and deadlock; sorting makes every
     * transaction acquire locks in the same global order, so a waiting cycle cannot form.
     */
    public UUID transfer(long from, long to, BigDecimal amount) {
        return tx.run(c -> transfer(c, from, to, amount));
    }

    /** Variant for callers that manage the transaction themselves (the caller commits). */
    public UUID transfer(Connection c, long from, long to, BigDecimal amount) throws SQLException {
        validate(from, to, amount);
        Map<Long, Wallet> locked = new HashMap<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id, currency, balance, version FROM wallet WHERE id IN (?, ?) ORDER BY id FOR UPDATE")) {
            ps.setLong(1, from);
            ps.setLong(2, to);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    locked.put(rs.getLong("id"), new Wallet(rs.getLong("id"), rs.getString("currency"),
                            rs.getBigDecimal("balance"), rs.getLong("version")));
                }
            }
        }
        return applyTransfer(c, locked, from, to, amount);
    }

    /**
     * ANTI-PATTERN kept for the deadlock demonstration: locks the source, then the destination, in the order the
     * caller named them. {@code afterFirstLock} lets a test freeze both transactions at the fatal moment.
     */
    public UUID transferUnordered(Connection c, long from, long to, BigDecimal amount, Runnable afterFirstLock)
            throws SQLException {
        validate(from, to, amount);
        Map<Long, Wallet> locked = new HashMap<>();
        for (long id : new long[]{from, to}) {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id, currency, balance, version FROM wallet WHERE id = ? FOR UPDATE")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    locked.put(id, new Wallet(id, rs.getString("currency"), rs.getBigDecimal("balance"), rs.getLong("version")));
                }
            }
            if (id == from) afterFirstLock.run();
        }
        return applyTransfer(c, locked, from, to, amount);
    }

    private UUID applyTransfer(Connection c, Map<Long, Wallet> locked, long from, long to, BigDecimal amount)
            throws SQLException {
        Wallet src = locked.get(from);
        Wallet dst = locked.get(to);
        if (src == null || dst == null) throw new IllegalArgumentException("unknown wallet");
        if (!src.currency().equals(dst.currency())) throw new IllegalArgumentException("currency mismatch");
        // Checked AFTER the lock: checking before it would be check-then-act on data someone else may change.
        if (from != SYSTEM_WALLET_ID && src.balance().compareTo(amount) < 0) throw new InsufficientFundsException(from);

        UUID transferId = UUID.randomUUID();
        // balance = balance + ? (relative), never a value computed in Java: even if the lock were lost, this
        // statement would not overwrite someone else's change with a stale absolute number.
        adjust(c, from, amount.negate());
        adjust(c, to, amount);
        ledger(c, transferId, from, amount.negate());
        ledger(c, transferId, to, amount);
        outbox(c, transferId, from, to, amount);
        return transferId;
    }

    private static void validate(long from, long to, BigDecimal amount) {
        if (from == to) throw new IllegalArgumentException("cannot transfer to the same wallet");
        if (amount.signum() <= 0) throw new IllegalArgumentException("amount must be positive");
    }

    private static void adjust(Connection c, long id, BigDecimal delta) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE wallet SET balance = balance + ?, version = version + 1 WHERE id = ?")) {
            ps.setBigDecimal(1, delta);
            ps.setLong(2, id);
            ps.executeUpdate();
        }
    }

    private static void ledger(Connection c, UUID transferId, long wallet, BigDecimal amount) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO ledger_entry (transfer_id, wallet_id, amount) VALUES (?, ?, ?)")) {
            ps.setObject(1, transferId);
            ps.setLong(2, wallet);
            ps.setBigDecimal(3, amount);
            ps.executeUpdate();
        }
    }

    private static void outbox(Connection c, UUID transferId, long from, long to, BigDecimal amount) throws SQLException {
        String payload = "{\"transferId\":\"" + transferId + "\",\"from\":" + from + ",\"to\":" + to
                + ",\"amount\":\"" + amount.toPlainString() + "\"}";
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO outbox (aggregate_id, event_type, payload) VALUES (?, 'TransferCompleted', ?::jsonb)")) {
            ps.setString(1, transferId.toString());
            ps.setString(2, payload);
            ps.executeUpdate();
        }
    }

    // ---------------------------------------------------------------- optimistic: version column

    public Wallet find(long id) {
        return tx.run(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id, currency, balance, version FROM wallet WHERE id = ?")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new IllegalArgumentException("unknown wallet " + id);
                    return new Wallet(rs.getLong("id"), rs.getString("currency"), rs.getBigDecimal("balance"), rs.getLong("version"));
                }
            }
        });
    }

    /** BROKEN on purpose: writes an absolute value computed from a possibly stale read (the lost-update bug). */
    public void saveBlind(long id, BigDecimal newBalance) {
        tx.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE wallet SET balance = ? WHERE id = ?")) {
                ps.setBigDecimal(1, newBalance);
                ps.setLong(2, id);
                return ps.executeUpdate();
            }
        });
    }

    /** The version predicate makes "0 rows updated" mean "somebody else got there first". */
    public void saveIfUnchanged(Wallet read, BigDecimal newBalance) {
        int rows = tx.run(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE wallet SET balance = ?, version = version + 1 WHERE id = ? AND version = ?")) {
                ps.setBigDecimal(1, newBalance);
                ps.setLong(2, read.id());
                ps.setLong(3, read.version());
                return ps.executeUpdate();
            }
        });
        if (rows == 0) throw new OptimisticLockException(read.id(), read.version());
    }

    // ---------------------------------------------------------------- atomic SQL: no read at all

    /** Eliminates the read-modify-write: the database applies the delta under its own row lock. */
    public void creditAtomically(long id, BigDecimal delta) {
        tx.run(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE wallet SET balance = balance + ?, version = version + 1 WHERE id = ?")) {
                ps.setBigDecimal(1, delta);
                ps.setLong(2, id);
                return ps.executeUpdate();
            }
        });
    }
}
