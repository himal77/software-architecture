package com.tradewind.ch06;

import java.math.BigDecimal;
import java.time.Instant;

/** A market-data quote. BigDecimal, never double, for the reasons established in Chapter 1. */
public record Quote(String symbol, BigDecimal price, Instant asOf) {
    public Quote {
        if (symbol == null || symbol.isBlank()) throw new IllegalArgumentException("symbol required");
        if (price == null || price.signum() <= 0) throw new IllegalArgumentException("price must be positive");
    }
}
