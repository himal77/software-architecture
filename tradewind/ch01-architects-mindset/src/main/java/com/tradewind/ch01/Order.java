package com.tradewind.ch01;

import java.time.Instant;
import java.util.UUID;

/**
 * The first domain object of the Tradewind platform: a limit order.
 * Invalid orders cannot be constructed, so the rest of the system never re-checks these rules.
 */
public record Order(UUID id, String accountId, String symbol, Side side,
                    long quantity, Money limitPrice, Instant createdAt) {

    public enum Side { BUY, SELL }

    public Order {
        if (id == null || accountId == null || accountId.isBlank()) {
            throw new IllegalArgumentException("id and accountId are required");
        }
        if (symbol == null || !symbol.matches("[A-Z0-9]{1,10}")) {
            throw new IllegalArgumentException("symbol must be 1-10 upper-case letters/digits: " + symbol);
        }
        if (side == null) {
            throw new IllegalArgumentException("side is required");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive: " + quantity);
        }
        if (limitPrice == null || limitPrice.amount().signum() <= 0) {
            throw new IllegalArgumentException("limitPrice must be positive");
        }
        if (createdAt == null) {
            throw new IllegalArgumentException("createdAt is required");
        }
    }

    /** What the order costs (BUY) or yields (SELL) if filled completely at its limit price. */
    public Money notional() {
        return limitPrice.times(quantity);
    }
}
