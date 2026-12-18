package com.tradewind.ch05;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * Transaction template. Commit on success, rollback on ANY throwable (including a checked one, unlike Spring's
 * default), and always release the connection. Never put a network call inside {@code body}: an open
 * transaction pins a snapshot, which stops VACUUM and holds row locks for as long as the call takes.
 */
public final class Tx {

    @FunctionalInterface
    public interface Work<T> {
        T apply(Connection c) throws SQLException;
    }

    private final Db db;

    public Tx(Db db) {
        this.db = db;
    }

    public <T> T run(Work<T> body) {
        return run(Connection.TRANSACTION_READ_COMMITTED, body);
    }

    public <T> T run(int isolation, Work<T> body) {
        try (Connection c = db.open()) {
            c.setAutoCommit(false);
            c.setTransactionIsolation(isolation);
            try {
                T result = body.apply(c);
                c.commit();
                return result;
            } catch (Throwable t) {
                try {
                    c.rollback();
                } catch (SQLException suppressed) {
                    t.addSuppressed(suppressed);
                }
                throw t instanceof SQLException se ? new DbException(se) : sneaky(t);
            }
        } catch (SQLException e) {
            throw new DbException(e);
        }
    }

    /**
     * SERIALIZABLE transactions may be aborted by the database at any time (SQLSTATE 40001). That is not an
     * error to surface to the user: it is the price of the guarantee, so EVERY serializable transaction must be
     * wrapped in a retry. The retried body re-reads, so it sees the other transaction's committed effects.
     */
    public <T> T runSerializable(int maxAttempts, Work<T> body) {
        for (int attempt = 1; ; attempt++) {
            try {
                return run(Connection.TRANSACTION_SERIALIZABLE, body);
            } catch (DbException e) {
                if (!e.isRetryable() || attempt >= maxAttempts) throw e;
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> RuntimeException sneaky(Throwable t) throws E {
        throw (E) t;
    }
}
