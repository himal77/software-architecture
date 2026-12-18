# Chapter 10 Project — The Event-Sourced Wallet and its Read Model

**Platform feature:** the Tradewind wallet stored as a stream of events, with a separate read model for balances.
**Concepts verified:** event sourcing, optimistic concurrency, snapshots, CQRS projections, idempotent handlers,
event schema evolution (upcasting), process managers.

## Concepts verified

- State is a fold over immutable events; replay always equals the live state.
- Commands are validated against state and produce events; a rejected command leaves no trace.
- Two concurrent writers cannot both win: the append carries the version the writer read.
- A snapshot is a cache, never the truth: snapshot plus tail equals full replay.
- A read model is derived data: it survives duplicate delivery and can be rebuilt from scratch.
- Old event shapes are migrated when read (upcasting); stored history is never rewritten.
- A process manager keeps a multi-step flow and its compensation in one place.

## What you build

| Class | Concept it proves |
|---|---|
| `WalletEvent` | Sealed, past-tense facts; the compiler forces every consumer to handle each type. |
| `Wallet` | Aggregate: `decide` methods validate and return events, `apply` only folds. Never negative balance. |
| `EventStore` | Append-only log with expected-version check and post-commit subscriptions. |
| `ConcurrencyException` | The signal that the stream moved since you read it. |
| `WalletService` | Command side of CQRS: load, decide, append with the version read. |
| `SnapshotPolicy`, `WalletRepository` | Snapshot every N events; rebuild from snapshot + tail gives identical state. |
| `BalanceProjection` | Query side: idempotent per-stream versioning, gap detection, rebuild from the log. |
| `RawEvent`, `EventCodec`, `EventUpcaster` | Persisted schema vs domain event; chained v1 -> v2 -> v3 migration at read time. |
| `TradeProcessManager` | Deposit -> trade -> settle with compensation and idempotent settlement. |

## Run it

```bash
cd tradewind
mvn -f ch10-advanced-patterns/pom.xml test
```

Expected: `Tests run: 30, Failures: 0` and `BUILD SUCCESS`. No Docker, no network.

## Exercises (change the code, watch a test go red, then green)

1. **Break optimistic concurrency.** In `EventStore.appendRaw`, remove the version check. Which tests fail? Why
   would the "racing writers" outcome now be unsafe in production?
2. **Skip the snapshot boundary maths.** Change `SnapshotPolicy.shouldSnapshot` to `versionAfter % every == 0`.
   Which test still passes, and what multi-event append would expose the bug? Write that test.
3. **Add a v3 event.** Add a `fee` field to `Deposited` (default `0.00`) through a new upcaster step and a new
   codec version. Prove v1, v2 and v3 history all replay to the same balance.
4. **Make the projection lie.** Delete the duplicate check in `BalanceProjection.handle`. Watch the duplicate-
   delivery test go red, then restore it and explain why "exactly once" delivery is not something you can rely on.

## Where this connects later

The wallet events are what the streaming layer (Chapter 7) would carry; the outbox pattern that publishes them
reliably is discussed in the chapter text but deliberately not implemented here. The projection is the pattern behind every dashboard and statement in Tradewind. Chapter 11 adds fencing and retries
around the same kind of writes, and the capstone (Chapter 16) wires the wallet into the trade flow.
