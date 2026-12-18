package com.tradewind.ch10;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

/**
 * The read model (the "Q" in CQRS): a denormalised balance per wallet, fed by events. Delivery is
 * at-least-once in real brokers, so the handler remembers the last version applied per stream and ignores
 * anything at or below it. Because it is derived data, it can be thrown away and rebuilt from the log.
 */
public final class BalanceProjection {
    private final Map<String, BigDecimal> balances = new HashMap<>();
    private final Map<String, Long> lastApplied = new HashMap<>();

    public void handle(StoredEvent se) {
        long last = lastApplied.getOrDefault(se.streamId(), 0L);
        if (se.version() <= last) return; // duplicate delivery
        if (se.version() != last + 1) {
            // a gap means we missed an event; applying later ones would silently corrupt the balance
            throw new IllegalStateException("gap in " + se.streamId() + ": have " + last + ", got " + se.version());
        }
        var delta = switch (se.event()) {
            case WalletEvent.Opened o -> BigDecimal.ZERO;
            case WalletEvent.Deposited d -> d.amount();
            case WalletEvent.Withdrawn w -> w.amount().negate();
            case WalletEvent.TradeSettled t -> t.delta();
        };
        balances.merge(se.streamId(), delta, BigDecimal::add);
        lastApplied.put(se.streamId(), se.version());
    }

    public void rebuild(EventStore store) {
        balances.clear();
        lastApplied.clear();
        store.readAll().forEach(this::handle);
    }

    public BigDecimal balanceOf(String walletId) {
        return balances.getOrDefault(walletId, BigDecimal.ZERO).setScale(2);
    }
}
