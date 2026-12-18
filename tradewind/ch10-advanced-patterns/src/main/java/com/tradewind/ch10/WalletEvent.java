package com.tradewind.ch10;

import java.math.BigDecimal;

/**
 * Facts that already happened, named in the past tense. Sealed so every consumer's switch is checked by the
 * compiler: adding an event type breaks every handler that forgot it, instead of silently ignoring it.
 */
public sealed interface WalletEvent {
    String walletId();

    record Opened(String walletId, String currency) implements WalletEvent {}

    /** {@code source} was added in schema v2; v1 history is upcast with "UNKNOWN". */
    record Deposited(String walletId, BigDecimal amount, String source) implements WalletEvent {}

    record Withdrawn(String walletId, BigDecimal amount) implements WalletEvent {}

    /** Signed delta: a BUY settles with a negative delta, a SELL with a positive one. */
    record TradeSettled(String walletId, String tradeId, BigDecimal delta) implements WalletEvent {}
}
