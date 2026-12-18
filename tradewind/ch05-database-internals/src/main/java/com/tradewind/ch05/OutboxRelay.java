package com.tradewind.ch05;

import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Polls the outbox and hands messages to a publisher (Kafka in production). Any number of relay instances may
 * run at once: {@code FOR UPDATE SKIP LOCKED} gives each one a DISJOINT batch without waiting for the others.
 *
 * <p>Delivery is AT-LEAST-ONCE: if the process dies after publishing but before commit, the rows reappear and are
 * published again. Consumers therefore deduplicate on the event id (Chapter 4's CloudEvent id).
 */
public class OutboxRelay {

    private final Tx tx;

    public OutboxRelay(Db db) {
        this.tx = new Tx(db);
    }

    /**
     * One claim-publish-mark cycle in a single short transaction. Keep the publisher fast: the row locks (and a
     * pinned snapshot) last as long as it runs. A publisher exception rolls everything back, so nothing is lost.
     */
    public int runOnce(int batchSize, Consumer<OutboxMessage> publisher) {
        return tx.run(c -> {
            List<OutboxMessage> batch = claim(c, batchSize);
            batch.forEach(publisher);
            markSent(c, batch);
            return batch.size();
        });
    }

    /**
     * Locks up to {@code limit} PENDING rows. The locks live until the caller's transaction ends; a crashed worker's
     * transaction rolls back and the rows become claimable again, so no lease/heartbeat table is needed.
     * The result is deliberately an incomplete view: rows locked by others are invisible, not waited for.
     */
    public List<OutboxMessage> claim(Connection c, int limit) throws SQLException {
        List<OutboxMessage> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id, aggregate_id, event_type, payload::text FROM outbox "
                        + "WHERE status = 'PENDING' ORDER BY id LIMIT ? FOR UPDATE SKIP LOCKED")) {
            ps.setInt(1, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new OutboxMessage(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)));
                }
            }
        }
        return out;
    }

    public void markSent(Connection c, List<OutboxMessage> batch) throws SQLException {
        if (batch.isEmpty()) return;
        Long[] ids = batch.stream().map(OutboxMessage::id).toArray(Long[]::new);
        Array idArray = c.createArrayOf("bigint", ids);
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE outbox SET status = 'SENT', sent_at = now() WHERE id = ANY (?)")) {
            ps.setArray(1, idArray);
            ps.executeUpdate();
        }
    }

    public long pendingCount() {
        return tx.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM outbox WHERE status = 'PENDING'");
                 ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        });
    }
}
