package com.tradewind.ch07;

import java.math.BigDecimal;
import java.time.Instant;

/** An OHLC candle for one symbol and one window. Immutable snapshot; the aggregator keeps the mutable state. */
public record Candle(String symbol, Instant windowStart, Instant windowEnd,
                     BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close,
                     long volume, int tradeCount) {}
