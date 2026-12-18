package com.tradewind.ch10;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The aggregate. State is nothing but a fold over events. Two separate responsibilities:
 * <ul>
 *   <li>decide methods validate a command against current state and RETURN events (no mutation);</li>
 *   <li>{@link #apply} only records what happened and never rejects, because a fact in history cannot be
 *       un-happened. All business rules live on the decide side.</li>
 * </ul>
 * Immutable, so a snapshot is simply a Wallet value.
 */
public record Wallet(String id, boolean opened, String currency, BigDecimal balance, long version,
                     Set<String> settledTrades) {

    public Wallet {
        balance = balance.setScale(2);
        settledTrades = Set.copyOf(settledTrades);
    }

    public static Wallet empty(String id) {
        return new Wallet(id, false, null, BigDecimal.ZERO, 0, Set.of());
    }

    // ---- fold side ----------------------------------------------------------------------------------

    public Wallet apply(WalletEvent e) {
        return switch (e) {
            case WalletEvent.Opened o -> new Wallet(id, true, o.currency(), balance, version + 1, settledTrades);
            case WalletEvent.Deposited d -> new Wallet(id, opened, currency, balance.add(d.amount()), version + 1, settledTrades);
            case WalletEvent.Withdrawn w -> new Wallet(id, opened, currency, balance.subtract(w.amount()), version + 1, settledTrades);
            case WalletEvent.TradeSettled t -> {
                var trades = new HashSet<>(settledTrades);
                trades.add(t.tradeId());
                yield new Wallet(id, opened, currency, balance.add(t.delta()), version + 1, trades);
            }
        };
    }

    public static Wallet replay(Wallet start, List<StoredEvent> events) {
        var w = start;
        for (var se : events) {
            w = w.apply(se.event());
        }
        return w;
    }

    // ---- decide side --------------------------------------------------------------------------------

    public List<WalletEvent> open(String currency) {
        if (opened) throw new IllegalStateException("wallet already open");
        return List.of(new WalletEvent.Opened(id, currency));
    }

    public List<WalletEvent> deposit(BigDecimal amount, String source) {
        requireOpen();
        requirePositive(amount);
        return List.of(new WalletEvent.Deposited(id, amount, source));
    }

    public List<WalletEvent> withdraw(BigDecimal amount) {
        requireOpen();
        requirePositive(amount);
        if (balance.compareTo(amount) < 0) {
            throw new InsufficientFundsException("balance " + balance + " < " + amount);
        }
        return List.of(new WalletEvent.Withdrawn(id, amount));
    }

    /** Idempotent by tradeId: a redelivered settlement command yields no new event. */
    public List<WalletEvent> settleTrade(String tradeId, BigDecimal delta) {
        requireOpen();
        if (settledTrades.contains(tradeId)) return List.of();
        if (balance.add(delta).signum() < 0) {
            throw new InsufficientFundsException("settling " + tradeId + " would make balance negative");
        }
        return List.of(new WalletEvent.TradeSettled(id, tradeId, delta));
    }

    private void requireOpen() {
        if (!opened) throw new IllegalStateException("wallet not open");
    }

    private static void requirePositive(BigDecimal amount) {
        if (amount.signum() <= 0) throw new IllegalArgumentException("amount must be positive");
    }
}
