package com.tradewind.ch02;

import java.time.Instant;
import java.util.UUID;

/** Copied (trimmed) from chapter 1 so this module builds on its own. */
public record Order(UUID id, String accountId, String symbol, Side side,
                    long quantity, Money limitPrice, Instant createdAt) {

    public enum Side { BUY, SELL }

    public Order {
        if (id == null || accountId == null || accountId.isBlank()) {
            throw new IllegalArgumentException("id and accountId are required");
        }
        if (symbol == null || !symbol.matches("[A-Z0-9]{1,10}")) {
            throw new IllegalArgumentException("invalid symbol: " + symbol);
        }
        if (side == null || createdAt == null) {
            throw new IllegalArgumentException("side and createdAt are required");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive: " + quantity);
        }
        if (limitPrice == null || limitPrice.amount().signum() <= 0) {
            throw new IllegalArgumentException("limitPrice must be positive");
        }
    }

    public Money notional() {
        return limitPrice.times(quantity);
    }
}
