package com.tradewind.ch15;

import java.util.List;

/**
 * Level-2 market data: aggregated depth per price, with no order ids (those are private to the exchange).
 * Bids are listed best (highest) first, asks best (lowest) first. {@code seq} is the last event included, so a
 * client can fetch a snapshot and then apply only deltas with a higher sequence: the snapshot + delta pattern
 * from the live order book design.
 */
public record L2Snapshot(long seq, List<Level> bids, List<Level> asks) {
    public record Level(long price, long quantity, int orders) {}

    public L2Snapshot {
        bids = List.copyOf(bids);
        asks = List.copyOf(asks);
    }
}
