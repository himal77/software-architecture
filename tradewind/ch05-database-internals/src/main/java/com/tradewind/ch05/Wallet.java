package com.tradewind.ch05;

import java.math.BigDecimal;

/** Snapshot of a wallet row as it was READ; {@code version} is the optimistic-locking token. */
public record Wallet(long id, String currency, BigDecimal balance, long version) {
}
