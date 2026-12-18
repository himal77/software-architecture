# Chapter 15 Project — The Tradewind Matching Engine

**Platform feature:** the heart of *Tradewind*: an order-matching engine with a price-time-priority order book.
**Concepts verified:** price-time priority, limit/market orders, IOC/FOK, partial fills, cancel/amend and queue priority, single-writer determinism, event-log replay, L2 market data as snapshot + deltas, property-based testing with a fixed seed.

## What you build

| Class | Concept it proves |
|---|---|
| `Order` | Integer ticks/lots (no floating point) and a small vocabulary: side, type (LIMIT/MARKET), time-in-force (GTC/IOC/FOK). Invalid orders become `Rejected` events, not exceptions. |
| `OrderBook` | Sorted price levels each holding a FIFO queue: best-price-first, then first-in-first-out; trades print at the RESTING order's price; O(1) cancel by id; FOK is decided before touching the book; amend that raises size or moves price loses priority. |
| `Event` | The output is an ordered fact log with gapless sequence numbers: `Accepted`, `Rejected`, `TradeEvent`, `Cancelled`, `Amended`, `BookDelta`. |
| `L2Snapshot` | Aggregated depth per price (no order ids); with `BookDelta` it is the snapshot + delta pattern of the live order book design. |
| `MatchingEngine` | One thread per symbol fed by a bounded queue: no locks, one total order of commands, deterministic output, replayable input log. |

## Run it

```bash
cd tradewind
mvn -f ch15-classic-designs/pom.xml test
```

Expected: `Tests run: 31, Failures: 0` and `BUILD SUCCESS` (about 1-2 seconds). The 20,000-command property tests use fixed seeds, so any failure reproduces exactly. The throughput test only asserts 100,000 orders in under 5 seconds.

## Exercises (change the code, watch a test go red, then green)

1. **Trade at the wrong price.** In `OrderBook.execute`, print the trade at the taker's `limit` instead of `levelPrice`. Which unit test fails? Does `noTradeExecutesWorseThanEitherSidesLimit` still catch it? (Trace through why "within both limits" alone would not, and what the extra maker-price assertion adds.)
2. **Break time priority.** In `amend`, keep queue position when size increases (skip the unlink/re-enter path). Which test fails, and what unfair behaviour does it model?
3. **Ignore the limit price.** Remove the `crosses(...)` check for LIMIT orders in the matching loop, so limit orders sweep any price. Which property test fails, and why does `bookIsNeverCrossedAfterAnyCommand` stay green? What does that tell you about needing several independent invariants?
4. **Add self-trade prevention.** Add an `accountId` to `Order` and make the engine cancel the taker's remaining quantity when it would match its own resting order. Write the unit test first, then check that the conservation property test still passes.

## Where this connects later

Chapter 14's gateway authenticates and authorizes before commands reach the engine's queue. In the capstone (Chapter 16) the `Event` stream feeds the wallet/settlement saga, market data fan-out (L2 deltas over WebSockets) and the audit log; the input command log is what makes disaster recovery and replay-based debugging possible.
