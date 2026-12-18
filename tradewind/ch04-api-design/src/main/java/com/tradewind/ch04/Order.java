package com.tradewind.ch04;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * The stored order. {@code ownerId} never appears in the public response: the client already knows who
 * it is, and leaking internal identifiers is how enumeration attacks start.
 * {@code seq} is a monotonic insertion number that backs the cursor (see {@link PageCursor}).
 */
public record Order(long seq, UUID id, String ownerId, String symbol, Side side, long quantity,
                    BigDecimal limitPrice, String status, Instant createdAt) {

    public enum Side { BUY, SELL }

    public OrderResponse toResponse() {
        return new OrderResponse(id.toString(), symbol, side.name(), quantity,
                limitPrice.toPlainString(), status, createdAt.toString());
    }
}
