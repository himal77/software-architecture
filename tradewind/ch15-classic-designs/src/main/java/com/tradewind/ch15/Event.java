package com.tradewind.ch15;

import com.tradewind.ch15.Order.Side;

/**
 * Everything the engine emits. Each event carries a gapless sequence number assigned by the book, so a
 * consumer can detect a missing message (gap) and a replay can be compared line by line. Records give a
 * deterministic {@code toString}, which the replay tests use as the byte-for-byte output format.
 *
 * Output is a LOG of facts, not mutable state: downstream systems (market data, clearing, the live order
 * book of the earlier design notes) all derive their view from the same ordered stream.
 */
public sealed interface Event {
    long seq();

    record Accepted(long seq, long orderId) implements Event {}

    record Rejected(long seq, long orderId, long quantity, String reason) implements Event {}

    /** Executed at the RESTING (maker) order's price, never the aggressor's limit. */
    record TradeEvent(long seq, long tradeId, long takerId, long makerId, Side takerSide, long price, long quantity)
            implements Event {}

    record Cancelled(long seq, long orderId, long quantity, String reason) implements Event {}

    record Amended(long seq, long orderId, long price, long quantity, boolean lostPriority) implements Event {}

    /** New TOTAL quantity at a price level (0 = level removed). Absolute values, so a lost delta is repairable by the next one. */
    record BookDelta(long seq, Side side, long price, long totalQuantity) implements Event {}
}
