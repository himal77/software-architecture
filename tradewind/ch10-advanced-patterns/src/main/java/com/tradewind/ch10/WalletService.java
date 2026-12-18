package com.tradewind.ch10;

import java.math.BigDecimal;
import java.util.List;
import java.util.function.Function;

/** The command side (the "C" in CQRS): load, decide, append with the version we read, then maybe snapshot. */
public final class WalletService {
    private final EventStore store;
    private final WalletRepository repository;

    public WalletService(EventStore store, WalletRepository repository) {
        this.store = store;
        this.repository = repository;
    }

    public Wallet open(String id, String currency) { return handle(id, w -> w.open(currency)); }

    public Wallet deposit(String id, BigDecimal amount, String source) { return handle(id, w -> w.deposit(amount, source)); }

    public Wallet withdraw(String id, BigDecimal amount) { return handle(id, w -> w.withdraw(amount)); }

    public Wallet settleTrade(String id, String tradeId, BigDecimal delta) { return handle(id, w -> w.settleTrade(tradeId, delta)); }

    public Wallet current(String id) { return repository.load(id); }

    private Wallet handle(String id, Function<Wallet, List<WalletEvent>> decide) {
        var before = repository.load(id);
        var events = decide.apply(before);
        if (events.isEmpty()) return before; // idempotent no-op
        // expected version = what we read; a concurrent writer makes this throw instead of overwriting
        store.append(id, before.version(), events);
        var after = before;
        for (var e : events) {
            after = after.apply(e);
        }
        repository.afterAppend(before, after);
        return after;
    }
}
