package com.tradewind.ch07;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A trade that happened on the platform.
 *
 * <p>{@code eventTime} is when the trade occurred (set by the producer); it is NOT when we received it.
 * Candles must be built from eventTime, otherwise a network delay would move a trade into the wrong minute.
 * {@code eventId} is unique per trade and is what makes consumers idempotent.
 */
public record TradeEvent(String eventId, String symbol, BigDecimal price, long quantity, Instant eventTime) {
    public TradeEvent {
        if (eventId == null || eventId.isBlank()) throw new IllegalArgumentException("eventId required");
        if (symbol == null || symbol.isBlank()) throw new IllegalArgumentException("symbol required");
        if (price == null || price.signum() <= 0) throw new IllegalArgumentException("price must be positive");
        if (quantity <= 0) throw new IllegalArgumentException("quantity must be positive");
        if (eventTime == null) throw new IllegalArgumentException("eventTime required");
    }
}
