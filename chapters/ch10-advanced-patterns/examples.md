# Chapter 10 — Worked Examples

Everything here also exists, with tests, in the chapter project (`tradewind/ch10-advanced-patterns`).

## Example 1 — State is a fold over events; commands decide, events record

```java
public List<WalletEvent> withdraw(BigDecimal amount) {          // decide: may refuse
    requireOpen(); requirePositive(amount);
    if (balance.compareTo(amount) < 0) throw new InsufficientFundsException(...);
    return List.of(new WalletEvent.Withdrawn(id, amount));
}

public Wallet apply(WalletEvent e) {                            // fold: never refuses
    return switch (e) {
        case WalletEvent.Withdrawn w -> new Wallet(id, opened, currency, balance.subtract(w.amount()), version + 1, settledTrades);
        // ...
    };
}
```

Replay is `events.stream().reduce(empty, Wallet::apply)`, and the test proves it equals the live state.
**Lesson:** validation belongs on the decide side only. An event in the log is a fact; if `apply` could reject
one, an old log could stop loading after a rule change. Rejected commands leave no events, so the log contains
only things that really happened, which is what makes it an audit trail you can trust for money.

## Example 2 — Optimistic concurrency with an expected version

```java
public synchronized long appendRaw(String streamId, long expectedVersion, List<RawEvent> raws) {
    var stream = streams.computeIfAbsent(streamId, k -> new ArrayList<>());
    if (stream.size() != expectedVersion) {
        throw new ConcurrencyException(streamId, expectedVersion, stream.size());
    }
    ...
}
```

Two requests both load the wallet at version 5, both decide "balance is enough", both try to append at expected
version 5. The first wins; the second gets `ConcurrencyException` and must reload and re-decide.
**Lesson:** no row lock is held while the user thinks or the network calls; conflicts are detected at commit.
This is cheap when conflicts are rare (one wallet rarely has two simultaneous writers) and is the event-store
equivalent of `UPDATE ... WHERE version = ?`. Pessimistic locking would only pay off for a hot aggregate.

## Example 3 — Snapshots are a cache, not the truth

```java
public Wallet load(String id) {
    var start = snapshots.getOrDefault(id, Wallet.empty(id));
    var tail  = store.read(id, start.version());      // only events AFTER the snapshot
    return Wallet.replay(start, tail);
}
public boolean shouldSnapshot(long before, long after) { return after / every > before / every; }
```

With `every = 10` and 26 events, `load` reads 6 events, not 26, and the result equals a full replay.
**Lesson:** the test `droppingSnapshotsChangesSpeedNotState` is the real contract. Because snapshots can be
deleted at any time without changing behaviour, they are safe to add late, as an optimisation, after you measure
a slow rehydrate. Note the "crossed a boundary" check: a command that appends several events can jump over
version 10, and `version % 10 == 0` would silently skip that snapshot.

## Example 4 — CQRS projection: idempotent, gap-aware, rebuildable

```java
public void handle(StoredEvent se) {
    long last = lastApplied.getOrDefault(se.streamId(), 0L);
    if (se.version() <= last) return;                  // duplicate: ignore
    if (se.version() != last + 1) throw new IllegalStateException("gap ...");
    balances.merge(se.streamId(), delta(se.event()), BigDecimal::add);
    lastApplied.put(se.streamId(), se.version());
}
```

**Lesson:** brokers deliver at least once, so a handler that adds on every call double-counts the day a consumer
restarts. Tracking the last applied version per stream makes duplicates harmless; refusing gaps turns silent
corruption into a loud error that triggers a rebuild. The projection is derived data, so `rebuild(store)` can
replace a corrupt one, or build a brand-new read model (say, a monthly statement) from history that already
exists. The price is eventual consistency: a test shows the read model lags until it catches up, so a user who
just deposited may briefly see the old balance, and the UI must be designed for that.

## Example 5 — Upcasting old events

```java
new RawEvent("Deposited", 1, Map.of("walletId", "w1", "amt", "40.00"))     // written by release 1

new EventUpcaster().register("Deposited", 1, d -> {
    d.put("amount", d.remove("amt"));
    d.put("source", "UNKNOWN");
    return d;
});
```

Reading yields `Deposited(w1, 40.00, "UNKNOWN")`; the stored bytes are untouched. Steps chain, so a v1 event
becomes v3 by passing through v1->v2 then v2->v3.
**Lesson:** events are immutable, so you cannot ALTER TABLE your way out of a schema change. Migrate on read,
keep each step tiny and tested, and choose explicit defaults ("UNKNOWN") so missing information stays visible.
Prefer additive changes; a rename like `amt` -> `amount` is exactly the kind of change that costs you an upcaster.

## Example 6 — Process manager vs choreography, and compensation

```java
case DEPOSITED -> {
    if (gateway.execute(processId)) move(processId, p, Step.TRADE_EXECUTED);
    else { wallets.withdraw(p.walletId(), p.deposit()); move(processId, p, Step.COMPENSATED); }
}
case TRADE_EXECUTED -> wallets.settleTrade(p.walletId(), processId, p.cost().negate()); // idempotent by tradeId
```

**Lesson:** a process manager keeps the flow, its current step and its compensation in one place, so you can
answer "where is process p1 stuck?" with a lookup. In pure choreography each service reacts to the last event
and the overall flow exists only in people's heads, which scales socially worse as steps are added. The price
is a central coordinator that must itself be durable. Whichever you pick, each step must be idempotent
(settlement is keyed by `tradeId`) because a crash between "do the step" and "record the step" means it will
run again. The related outbox pattern solves the same dual-write problem on the publishing side: write the event
and the "to publish" record in one local transaction, and let a relay publish it later, at least once.
