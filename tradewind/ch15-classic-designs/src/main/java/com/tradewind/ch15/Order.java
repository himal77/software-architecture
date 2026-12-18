package com.tradewind.ch15;

/**
 * An instruction to the matching engine. Prices are integer ticks and quantities integer lots: the engine
 * never touches floating point or BigDecimal, so matching is exact and fast, and the gateway in front of it
 * owns the conversion to and from Money (Chapter 1).
 *
 * Validation is NOT in the constructor on purpose: a malformed order arriving from the network must produce a
 * deterministic, replayable {@code Rejected} event in the log, not an exception that kills the engine thread.
 */
public record Order(long id, Side side, Type type, TimeInForce tif, long price, long quantity) {

    public enum Side { BUY, SELL;
        public Side opposite() { return this == BUY ? SELL : BUY; }
    }

    public enum Type { LIMIT, MARKET }

    /** GTC rests the remainder; IOC cancels the remainder; FOK fills completely or not at all. */
    public enum TimeInForce { GTC, IOC, FOK }

    public static Order limit(long id, Side side, long price, long qty) {
        return new Order(id, side, Type.LIMIT, TimeInForce.GTC, price, qty);
    }

    public static Order limit(long id, Side side, long price, long qty, TimeInForce tif) {
        return new Order(id, side, Type.LIMIT, tif, price, qty);
    }

    /** Market orders carry no price and never rest; they are IOC by nature. */
    public static Order market(long id, Side side, long qty) {
        return new Order(id, side, Type.MARKET, TimeInForce.IOC, 0, qty);
    }
}
