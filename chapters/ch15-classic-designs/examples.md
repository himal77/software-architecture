# Chapter 15 — Worked Examples

Everything here exists, with tests, in the chapter project (`tradewind/ch15-classic-designs`).

## Example 1 — Price-time priority with a sorted map of FIFO queues

```java
private final TreeMap<Long, PriceLevel> bids = new TreeMap<>(Comparator.reverseOrder()); // firstKey = best bid
private final TreeMap<Long, PriceLevel> asks = new TreeMap<>();                           // firstKey = best ask
private static final class PriceLevel { LinkedHashMap<Long, Resting> queue; long total; }
```

Matching rule: the best price wins; at equal price the earliest arrival wins. A `TreeMap` gives the best price in
O(log P) and a `LinkedHashMap` per level gives FIFO order *and* O(1) removal by id. A plain priority queue also
orders by price-then-sequence, but cancelling an order from the middle of a heap is O(n), and cancels are the bulk of
real exchange traffic. A secondary `HashMap<id, order>` finds the order for a cancel.

Test: `samePriceIsFilledInArrivalOrder` (a market buy of 12 fills makers 1, 2, 3 in that order with 5, 5, 2) and the
property test `makersAreAlwaysFilledInFifoOrderWithinAPriceLevel` over 20,000 random commands.

**Lesson:** pick the data structure from the operation mix, not from the textbook name of the algorithm.

## Example 2 — The trade prints at the resting order's price

```java
book.submit(Order.limit(1, SELL, 100, 10));
book.submit(Order.limit(2, BUY, 105, 10));   // trade: price 100, qty 10, maker=1, taker=2
```

The buyer said "up to 105" and pays 100: the maker was there first, and its quoted price is the one it committed to.
Price improvement goes to the aggressor. A market order is the same rule applied repeatedly: it sweeps levels and pays
each level's own price (`marketOrderSweepsMultipleLevelsAndPaysEachLevelsPrice`). The property test asserts the stronger
statement "trade price equals the maker's limit" for thousands of trades.

**Lesson:** the matching rules are the specification; write them as assertions that run against randomly generated
input, not only against the three scenarios you thought of.

## Example 3 — IOC, FOK and market orders: what happens to the remainder

| Order | Fills what it can | Remainder |
|---|---|---|
| Limit GTC | yes | rests in the book |
| Limit IOC | yes | cancelled immediately |
| Limit FOK | all or nothing | whole order cancelled, **no trades emitted** |
| Market | yes, at any price | cancelled; if the book is empty the order is rejected |

```java
if (tif == TimeInForce.FOK && availableAtOrBetter(side, type, limit, qty) < qty) {
    out.add(new Cancelled(++seq, id, qty, "FOK not fully fillable"));   // decided BEFORE touching the book
    return;
}
```

FOK checks liquidity first instead of trading and then "undoing", because trades are facts already published
downstream. A market order against an empty book is rejected rather than resting: a price-less order sitting in the book
would execute later at whatever price turns up (`marketOrderAgainstEmptyBookIsRejectedAndNeverRests`).

**Lesson:** an event-sourced system cannot take things back; it must decide first and emit second.

## Example 4 — Why amend can cost you your place in the queue

```java
if (newPrice == r.price && newQty <= r.remaining) { /* shrink in place: keeps priority */ }
else { unlink(r); /* re-enter at the back as a fresh GTC limit, may cross and trade immediately */ }
```

Reducing size gives liquidity away, so the order may keep its position. Raising size or changing price is economically a
new order. Otherwise a trader could queue a tiny order early, then inflate it and jump ahead of everyone who
waited. Tests: `reducingSizeKeepsQueuePosition`, `increasingSizeLosesQueuePosition`,
`amendingPriceAcrossTheBookExecutesImmediately`.

**Lesson:** fairness rules are business rules that must be encoded and tested, not implied by data structure behaviour.

## Example 5 — One thread per symbol, no locks, deterministic replay

```java
Command c = queue.take();          // the queue order IS the sequence
inputLog.add(c);
output.addAll(apply(book, c));     // one thread mutates the book; nothing is shared
```

Matching is order-dependent, so what you need is a single total order of commands, not parallelism inside the book.
One thread owns one symbol's book, so no lock exists and no thread can see a half-updated book. Because output is a
pure function of the input log, a standby engine replaying the same log reaches the same state (failover),
and an auditor can re-run a day. Scale-out is by sharding symbols across engines.

`concurrentProducersStillYieldAReplayableDeterministicLog`: four producer threads race, which makes the interleaving
nondeterministic, yet replaying the recorded input log reproduces the live output exactly (compared as rendered text).
The bounded queue also gives back-pressure when the engine is saturated.

**Lesson:** determinism comes from fixing the input order at one point, not from making everything thread-safe.

## Example 6 — L2 market data as snapshot + deltas

```java
record BookDelta(long seq, Side side, long price, long totalQuantity) implements Event {}   // 0 = level removed
```

Clients do not receive every order. They get an aggregated snapshot (`L2Snapshot`: price, total quantity, number of
orders; no ids) and then deltas carrying the *absolute* new total for a level, one per touched level per command. Absolute
values make deltas idempotent and let a lost message be repaired by the next one for that level, and the gapless `seq`
tells a client when it missed something and must re-fetch the snapshot. This is the design from the live order book
notes (snapshot on connect, batched deltas afterwards).

Test: `applyingDeltasToAnEmptyL2ReproducesTheBookSnapshot` rebuilds the book from nothing using only the delta stream
over 20,000 random commands and compares it with the engine's own snapshot.

**Lesson:** publish state changes as an ordered, sequenced log; every derived view (market data, clearing, audit) then
becomes a replayable projection of it.
